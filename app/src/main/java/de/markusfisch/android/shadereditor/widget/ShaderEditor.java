package de.markusfisch.android.shadereditor.widget;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.os.Build;
import android.text.Editable;
import android.text.InputFilter;
import android.text.InputType;
import android.text.Layout;
import android.text.Spannable;
import android.text.SpannableStringBuilder;
import android.text.Spanned;
import android.text.TextPaint;
import android.text.TextWatcher;
import android.text.style.BackgroundColorSpan;
import android.text.style.ForegroundColorSpan;
import android.text.style.LineHeightSpan;
import android.text.style.ReplacementSpan;
import android.util.AttributeSet;
import android.view.KeyEvent;
import android.view.inputmethod.EditorInfo;
import android.view.inputmethod.InputConnection;

import androidx.annotation.ColorInt;
import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.annotation.RequiresApi;
import androidx.core.content.ContextCompat;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.FutureTask;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import de.markusfisch.android.shadereditor.R;
import de.markusfisch.android.shadereditor.app.ShaderEditorApp;
import de.markusfisch.android.shadereditor.highlighter.EditedRange;
import de.markusfisch.android.shadereditor.highlighter.Highlight;
import de.markusfisch.android.shadereditor.highlighter.TokenDiff;
import de.markusfisch.android.shadereditor.opengl.ShaderError;
import de.markusfisch.android.shadereditor.syntax.GlslCompletion;
import de.markusfisch.android.shadereditor.syntax.GlslLexer;
import de.markusfisch.android.shadereditor.syntax.Style;
import de.markusfisch.android.shadereditor.syntax.Tokens;
import de.markusfisch.android.shadereditor.view.UndoRedo;

public class ShaderEditor extends LineNumberEditText {
	private static final Pattern PATTERN_TRAILING_WHITE_SPACE = Pattern.compile(
			"[\\t ]+$",
			Pattern.MULTILINE);
	private static final Pattern PATTERN_INSERT_UNIFORM = Pattern.compile(
			"^([ \t]*uniform.+)$",
			Pattern.MULTILINE);
	private static final Pattern PATTERN_ENDIF = Pattern.compile(
			"(#endif)\\b");
	private static final Pattern PATTERN_PREAMBLE = Pattern.compile(
			"\\G(?:\\s+|//[^\\n]*(?:\\n|$)|/\\*[\\s\\S]*?\\*/|" +
					"#[^\\n]*(?:\\n|$)|" +
					"precision\\s+(?:lowp|mediump|highp)\\s+\\w+\\s*;)");
	private static final Pattern PATTERN_NO_BREAK_SPACE = Pattern.compile(
			"\\xA0");
	private static final ArrayList<String> DEFAULT_COMPLETIONS = new ArrayList<>();
	private static final Tokens NO_TOKENS = GlslLexer.lex("");

	static {
		DEFAULT_COMPLETIONS.add("{");
		DEFAULT_COMPLETIONS.add("}");
		DEFAULT_COMPLETIONS.add("(");
		DEFAULT_COMPLETIONS.add(")");
		DEFAULT_COMPLETIONS.add("[");
		DEFAULT_COMPLETIONS.add("]");
	}

	private int revision = 0;
	private final int[] colors = new int[Style.values().length];
	private final TokenListUpdater tokenListUpdater = new TokenListUpdater(
			(tokenRevision, tokens, text) -> post(() -> {
				if (tokenRevision == revision) {
					provideCompletions(tokens, text);
				}
			}));
	private final Runnable updateRunnable = new Runnable() {
		@Override
		public void run() {
			Editable e = getText();

			if (e != null) {
				if (onEditPausedListener != null) {
					onEditPausedListener.onEditPaused(e.toString());
				}

				highlightWithoutChange(e);
			}

		}
	};

	@Nullable
	private OnTextModifiedListener onTextModifiedListener;
	@Nullable
	private OnEditPausedListener onEditPausedListener;
	@Nullable
	private CodeCompletionListener codeCompletionListener;
	@Nullable
	private UndoRedo undoRedo;
	private int updateDelay = 1000;
	@NonNull
	private List<ShaderError> shaderErrors = Collections.emptyList();
	private boolean highlightErrorsAfterLayout;
	private boolean isUserInteraction = true;
	private int colorError;
	private int textColor;
	private int tabWidthInCharacters = 0;
	private int tabWidth = 0;
	private Tokens tokens = NO_TOKENS;
	private final EditedRange editedRange = new EditedRange();
	private boolean isApplyingEdit = false;

	public ShaderEditor(Context context) {
		super(context);
		init(context);
	}

	public ShaderEditor(
			@NonNull Context context,
			@Nullable AttributeSet attrs) {
		super(context, attrs);
		init(context);
	}

	private static <T> void clearSpans(Spannable e,
			int start, int end, Class<T> clazz) {
		// Remove foreground color spans.
		T[] spans = e.getSpans(
				start,
				end,
				clazz);
		for (T span : spans) {
			e.removeSpan(span);
		}
	}

	static String convertShaderToySource(String src,
			CharSequence inserted) {
		if (!ShaderToySource.needsConversion(src, inserted)) {
			return null;
		}
		// Only include and translate uniforms that have an equivalent.
		return "#ifdef GL_FRAGMENT_PRECISION_HIGH\n" +
				"precision highp float;\n" +
				"#else\n" +
				"precision mediump float;\n" +
				"#endif\n\n" +
				ShaderToySource.declarations(src) +
				ShaderToySource.rename(src) +
				"\n\nvoid main() {\n" +
				"\tvec4 fragment_color;\n" +
				"\tmainImage(fragment_color, gl_FragCoord.xy);\n" +
				"\tgl_FragColor = fragment_color;\n" +
				"}\n";
	}

	public void setOnEditPausedListener(
			@Nullable OnEditPausedListener listener) {
		onEditPausedListener = listener;
	}

	public void setOnTextModifiedListener(
			@Nullable OnTextModifiedListener listener) {
		onTextModifiedListener = listener;
	}

	public void setOnCompletionsListener(
			@Nullable CodeCompletionListener listener) {
		codeCompletionListener = listener;
	}

	public void setUndoRedo(@Nullable UndoRedo undoRedo) {
		this.undoRedo = undoRedo;
	}

	@Override
	public boolean onKeyShortcut(int keyCode, KeyEvent event) {
		if (keyCode == KeyEvent.KEYCODE_Z &&
				event.hasModifiers(KeyEvent.META_CTRL_ON)) {
			return onTextContextMenuItem(android.R.id.undo);
		}
		if ((keyCode == KeyEvent.KEYCODE_Z && event.hasModifiers(
				KeyEvent.META_CTRL_ON | KeyEvent.META_SHIFT_ON)) ||
				(keyCode == KeyEvent.KEYCODE_Y &&
						event.hasModifiers(KeyEvent.META_CTRL_ON))) {
			return onTextContextMenuItem(android.R.id.redo);
		}
		return super.onKeyShortcut(keyCode, event);
	}

	@Override
	public boolean onTextContextMenuItem(int id) {
		// Keyboards ask for undo and redo through this too.
		if (undoRedo != null && id == android.R.id.undo) {
			undoRedo.undo();
			return true;
		}
		if (undoRedo != null && id == android.R.id.redo) {
			undoRedo.redo();
			return true;
		}
		return super.onTextContextMenuItem(id);
	}

	public void setUpdateDelay(int ms) {
		updateDelay = ms;
	}

	public void setTabWidth(int characters) {
		if (tabWidthInCharacters == characters) {
			return;
		}

		tabWidthInCharacters = characters;
		tabWidth = Math.round(getPaint().measureText("m") * characters);
	}

	public boolean hasErrors() {
		return !shaderErrors.isEmpty();
	}

	public List<ShaderError> getErrors() {
		return shaderErrors;
	}

	public void setErrors(@NonNull List<ShaderError> errorLines) {
		this.shaderErrors = errorLines;
	}

	public void updateHighlighting() {
		Editable text = getText();
		if (text != null) {
			highlightWithoutChange(text);
		}
	}

	private void clearError(@Nullable Spannable e) {
		if (e == null) {
			return;
		}
		clearSpans(e, 0, e.length(), BackgroundColorSpan.class);
	}

	@Override
	protected void onLayout(boolean changed, int left, int top, int right,
			int bottom) {
		super.onLayout(changed, left, top, right, bottom);
		if (highlightErrorsAfterLayout) {
			highlightErrorsAfterLayout = false;
			post(this::updateErrorHighlighting);
		}
	}

	private void highlightErrors(List<ShaderError> shaderErrors) {
		Spannable e = getText();
		clearError(e);
		if (e == null || e.length() == 0) {
			return;
		}
		// Errors can arrive before the first layout.
		Layout layout = getLayout();
		if (layout == null) {
			highlightErrorsAfterLayout = true;
			return;
		}
		for (ShaderError shaderError : shaderErrors) {
			int line = shaderError.getLine() - 1;
			if (line < 0 || line >= layout.getLineCount()) {
				continue;
			}
			e.setSpan(
					new BackgroundColorSpan(colorError),
					layout.getLineStart(line),
					layout.getLineEnd(line),
					Spannable.SPAN_EXCLUSIVE_EXCLUSIVE);
		}
	}

	public void updateErrorHighlighting() {
		Spannable e = getText();
		clearError(e);
		if (!shaderErrors.isEmpty()) {
			highlightErrors(shaderErrors);
		}
	}

	public void setTextHighlighted(CharSequence text) {
		if (text == null) {
			text = "";
		}

		cancelUpdate();

		shaderErrors = Collections.emptyList();

		isUserInteraction = false;

		// `setText` can't be overridden
		tokenListUpdater.update(text, ++revision);
		setText(highlight(new SpannableStringBuilder(text), true));
		editedRange.reset();
		isUserInteraction = true;

		Editable e = getText();
		if (e != null) {
			var str = e.toString();
			if (onTextModifiedListener != null) {
				onTextModifiedListener.onTextModified();
			}
			if (onEditPausedListener != null) {
				onEditPausedListener.onEditPaused(str);
			}
		}
	}

	public String getCleanText() {
		Editable text = getText();
		if (text == null) {
			return "";
		}
		return PATTERN_TRAILING_WHITE_SPACE
				.matcher(text)
				.replaceAll("");
	}

	// A completion replaces the rest of the word after the caret, too.
	public void insert(@NonNull CharSequence text, boolean completesWord) {
		int start = getSelectionStart();
		int end = getSelectionEnd();
		Editable e = getText();
		if (e == null) {
			return;
		}
		if (completesWord && start == end) {
			end = GlslCompletion.wordEnd(e, start);
		}
		e.replace(Math.min(start, end),
				Math.max(start, end),
				text,
				0,
				text.length());
		if (completesWord) {
			setSelection(Math.min(start, end) + text.length());
		}
	}

	public void navigateToLine(int lineNumber) {
		// Navigate to start of line if not already there.
		if (lineNumber < 1) {
			return;
		}
		Layout layout = getLayout();
		int lineStart = layout.getLineStart(lineNumber - 1);
		int lineEnd = layout.getLineEnd(lineNumber - 1);
		if (getSelectionStart() >= lineStart &&
				getSelectionEnd() <= lineEnd) {
			return;
		}
		setSelection(lineStart, lineStart);
	}

	public void addUniform(String statement) {
		if (statement == null) {
			return;
		}

		Editable e = getText();
		if (e == null) {
			return;
		}
		addUniform(e, statement);
	}

	static void addUniform(Editable e, String statement) {
		removeUniform(e, statement);

		Matcher m = PATTERN_INSERT_UNIFORM.matcher(e);
		int start = -1;

		while (m.find()) {
			start = m.end();
		}

		if (start > -1) {
			// Add line break before statement because it's
			// inserted before the last line-break.
			statement = "\n" + statement;
		} else {
			// Add a line break after statement if there's no
			// uniform already.
			statement += "\n";

			// Add an empty line between the last #endif
			// and the now following uniform.
			if ((start = endIndexOfLastEndIf(e)) > -1) {
				statement = "\n" + statement;
			} else {
				start = endIndexOfPreamble(e);
				if (start > 0 && e.charAt(start - 1) != '\n') {
					statement = "\n" + statement;
				}
			}
		}

		e.insert(start, statement);
	}

	/**
	 * Define functions required for AutoFill API
	 */
	@RequiresApi(api = Build.VERSION_CODES.O)
	@Override
	public int getAutofillType() {
		return AUTOFILL_TYPE_NONE;
	}

	@Nullable
	@Override
	public InputConnection onCreateInputConnection(
			@NonNull EditorInfo outAttrs) {
		InputConnection connection = super.onCreateInputConnection(outAttrs);
		if (ShaderEditorApp.preferences.hideNativeSuggestions()) {
			outAttrs.inputType = InputType.TYPE_NULL;
		}
		return connection;
	}

	@Override
	protected void onSelectionChanged(int selStart, int selEnd) {
		super.onSelectionChanged(selStart, selEnd);
		Editable text = getText();
		Tokens completedTokens;
		if (text != null &&
				codeCompletionListener != null &&
				getSelectionStart() == getSelectionEnd() &&
				!isApplyingEdit &&
				(completedTokens = tokenListUpdater.getCompletedTokens(revision)) != null) {
			provideCompletions(completedTokens, text);
		}
	}

	private static void removeUniform(Editable e, String statement) {
		if (statement == null) {
			return;
		}

		String regex = "^(" + statement.replace(" ", "[ \\t]+");
		int p = regex.indexOf(";");
		if (p > -1) {
			regex = regex.substring(0, p);
		}
		// Only the whole name: adding time must not remove timeScale.
		regex += "\\b.*\\n)$";

		Matcher m = Pattern.compile(regex, Pattern.MULTILINE).matcher(e);
		if (m.find()) {
			e.delete(m.start(), m.end());
		}
	}

	static int endIndexOfLastEndIf(CharSequence e) {
		Matcher m = PATTERN_ENDIF.matcher(e);
		int idx = -1;

		while (m.find()) {
			idx = m.end();
		}

		if (idx >= 0 && idx < e.length() && e.charAt(idx) == '\r') {
			++idx;
		}
		if (idx >= 0 && idx < e.length() && e.charAt(idx) == '\n') {
			++idx;
		}
		return idx;
	}

	static int endIndexOfPreamble(CharSequence source) {
		Matcher matcher = PATTERN_PREAMBLE.matcher(source);
		int end = 0;
		while (matcher.find()) {
			end = matcher.end();
			while (end < source.length() && hasLineContinuation(source, end)) {
				int next = end;
				while (next < source.length() && source.charAt(next) != '\n') {
					++next;
				}
				end = next < source.length() ? next + 1 : next;
			}
			matcher.region(end, source.length());
		}
		return end;
	}

	private static boolean hasLineContinuation(CharSequence source, int end) {
		if (end < 2 || source.charAt(end - 1) != '\n') {
			return false;
		}
		int last = end - 2;
		if (source.charAt(last) == '\r') {
			--last;
		}
		return last >= 0 && source.charAt(last) == '\\';
	}

	private void init(@NonNull Context context) {
		// Setting this through XML does not work
		setHorizontallyScrolling(true);
		// EditorFragment saves text and selection because the view state
		// would include all spans and the undo history and get too big.
		setSaveEnabled(false);

		setFilters(new InputFilter[]{(source,
				start, end,
				dest, dstart, dend) -> {
			if (isUserInteraction &&
					end - start == 1 &&
					start < source.length() &&
					dstart < dest.length()) {
				char c = source.charAt(start);

				if (c == '\n') {
					return autoIndent(source, dest, dstart, dend);
				}
			}

			return source;
		}});

		addTextChangedListener(new TextWatcher() {
			private int start = 0;
			private int count = 0;

			@Override
			public void onTextChanged(
					CharSequence s,
					int start,
					int before,
					int count) {
				this.start = start;
				this.count = count;
				editedRange.replace(start, before, count);
			}

			@Override
			public void beforeTextChanged(
					CharSequence s,
					int start,
					int count,
					int after) {
				isApplyingEdit = true;
			}

			@Override
			public void afterTextChanged(Editable e) {
				cancelUpdate();
				convertTabs(e, start, count);

				String converted = convertShaderToySource(e.toString(),
						e.subSequence(start, Math.min(start + count, e.length())));
				if (converted != null) {
					setTextHighlighted(converted);
				}

				if (!isUserInteraction) {
					isApplyingEdit = false;
					return;
				}

				if (onTextModifiedListener != null) {
					onTextModifiedListener.onTextModified();
				}

				isApplyingEdit = false;
				tokenListUpdater.update(e, ++revision);
				postDelayed(updateRunnable, updateDelay);
			}
		});

		setSyntaxColors(context);
		setUpdateDelay(ShaderEditorApp.preferences.getUpdateDelay());
		setTabWidth(ShaderEditorApp.preferences.getTabWidth());

		setOnKeyListener((v, keyCode, event) -> {
			if (ShaderEditorApp.preferences.useTabForIndent() &&
					event.getAction() == KeyEvent.ACTION_DOWN &&
					keyCode == KeyEvent.KEYCODE_TAB) {
				// Insert a tab character instead of doing focus
				// navigation.
				insert("\t", false);
				return true;
			}
			return false;
		});
	}

	private void setSyntaxColors(Context context) {
		for (Style style : Style.values()) {
			colors[style.ordinal()] =
					ContextCompat.getColor(context, Highlight.colorOf(style));
		}
		textColor = ContextCompat.getColor(context, R.color.editor_text);
		colorError = ContextCompat.getColor(
				context,
				R.color.syntax_error);
	}

	private void cancelUpdate() {
		removeCallbacks(updateRunnable);
	}

	@Override
	protected void onDetachedFromWindow() {
		super.onDetachedFromWindow();
		cancelUpdate();
		tokenListUpdater.shutdown();
	}

	private void highlightWithoutChange(@NonNull Editable e) {
		isUserInteraction = false;
		highlight(e, false);
		isUserInteraction = true;
	}

	private Editable highlight(@NonNull Editable e, boolean complete) {
		int length = e.length();

		clearError(e);

		if (length == 0) {
			tokens = NO_TOKENS;
			editedRange.reset();
			return e;
		}

		// When pasting text from other apps, e.g. Github Mobile code
		// viewer, the text can be tainted with No-Break Space (U+00A0)
		// characters.
		for (Matcher m = PATTERN_NO_BREAK_SPACE.matcher(e); m.find(); ) {
			e.replace(m.start(), m.end(), " ");
		}

		if (ShaderEditorApp.preferences.disableHighlighting() &&
				length > 4096) {
			clearSpans(e, 0, length, ForegroundColorSpan.class);
			return e;
		}
		Tokens newTokens = tokenListUpdater.ensureUpdated(e, revision);

		if (complete) {
			clearSpans(e, 0, length, ForegroundColorSpan.class);
			for (int i = 0, size = newTokens.size(); i < size; ++i) {
				@ColorInt int color = colors[newTokens.style(i).ordinal()];
				if (color != textColor) {
					e.setSpan(
							new ForegroundColorSpan(color),
							newTokens.start(i), newTokens.end(i),
							Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
				}
			}
		} else {
			EditedRange.Restyle restyle = editedRange.restyle(newTokens,
					TokenDiff.of(tokens, newTokens));
			if (restyle.start < restyle.end) {
				clearSpans(e, restyle.start, restyle.end, ForegroundColorSpan.class);
			}
			for (int i = restyle.firstToken; i < restyle.endToken; ++i) {
				e.setSpan(
						new ForegroundColorSpan(
								colors[newTokens.style(i).ordinal()]),
						newTokens.start(i),
						newTokens.end(i),
						Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
			}
		}

		tokens = newTokens;
		editedRange.reset();

		return e;
	}

	private void provideCompletions(
			@NonNull Tokens tokens,
			@NonNull CharSequence text) {
		CodeCompletionListener listener = codeCompletionListener;
		if (listener == null) {
			return;
		}
		int start = getSelectionStart();
		int index = GlslCompletion.tokenBefore(tokens, start);
		if (index < 0) {
			listener.onCodeCompletions(DEFAULT_COMPLETIONS, 0);
			return;
		}
		if (GlslCompletion.isInComment(tokens, text, index, start)) {
			listener.onCodeCompletions(Collections.emptyList(), 0);
			return;
		}
		int positionInToken = start - tokens.start(index);
		List<String> completions = GlslCompletion.words(
				text.subSequence(tokens.start(index), start).toString(),
				tokens.inDirective(index));

		if (completions.isEmpty()) {
			completions = DEFAULT_COMPLETIONS;
			positionInToken = 0;
		}
		if (completions.size() == 1 && completions.get(0).contentEquals(
				text.subSequence(tokens.start(index), start))) {
			completions = DEFAULT_COMPLETIONS;
			positionInToken = 0;
		}
		listener.onCodeCompletions(
				completions,
				positionInToken);
	}

	private CharSequence autoIndent(
			CharSequence source,
			Spanned dest,
			int dstart,
			int dend) {
		String indent = "";
		int istart = dstart - 1;

		// Find start of this line.
		boolean dataBefore = false;
		int pt = 0;

		for (; istart > -1; --istart) {
			char c = dest.charAt(istart);

			if (c == '\n') {
				break;
			}

			if (c != ' ' && c != '\t') {
				if (!dataBefore) {
					// Indent always after those characters.
					if (c == '{' ||
							c == '+' ||
							c == '-' ||
							c == '*' ||
							c == '/' ||
							c == '%' ||
							c == '^' ||
							c == '=') {
						--pt;
					}

					dataBefore = true;
				}

				// Parenthesis counter.
				if (c == '(') {
					--pt;
				} else if (c == ')') {
					++pt;
				}
			}
		}

		// Copy indent of this line into the next.
		if (istart > -1) {
			char charAtCursor = dest.charAt(dstart);
			int iend;

			for (iend = ++istart; iend < dend; ++iend) {
				char c = dest.charAt(iend);

				// Auto expand comments.
				if (charAtCursor != '\n' &&
						c == '/' &&
						iend + 1 < dend &&
						dest.charAt(iend) == c) {
					iend += 2;
					break;
				}

				if (c != ' ' && c != '\t') {
					break;
				}
			}

			indent += dest.subSequence(istart, iend);
		}

		// Add new indent.
		if (pt < 0) {
			indent += "\t";
		}

		// Append white space of previous line and new indent.
		return source + indent;
	}

	private void convertTabs(Editable e, int start, int count) {
		clearSpans(e, start, count, TabWidthSpan.class);
		if (tabWidth < 1) {
			return;
		}

		String s = e.toString();

		for (int stop = start + count;
				(start = s.indexOf("\t", start)) > -1 && start < stop;
				++start) {
			e.setSpan(
					new TabWidthSpan(tabWidth),
					start,
					start + 1,
					Spannable.SPAN_EXCLUSIVE_EXCLUSIVE);
		}
	}

	@FunctionalInterface
	public interface OnEditPausedListener {
		void onEditPaused(@NonNull String text);
	}

	@FunctionalInterface
	public interface OnTextModifiedListener {
		void onTextModified();
	}

	@FunctionalInterface
	public interface CodeCompletionListener {
		void onCodeCompletions(@NonNull List<String> completions, int position);
	}

	@FunctionalInterface
	interface OnTokenized {
		void onTokens(int revision, @NonNull Tokens tokens, @NonNull CharSequence text);
	}

	private static class TabWidthSpan
			extends ReplacementSpan
			implements LineHeightSpan.WithDensity {
		private final int width;

		private TabWidthSpan(int width) {
			this.width = width;
		}

		@Override
		public int getSize(
				@NonNull Paint paint,
				CharSequence text,
				int start,
				int end,
				Paint.FontMetricsInt fm) {
			return width;
		}

		@Override
		public void draw(
				@NonNull Canvas canvas,
				CharSequence text,
				int start,
				int end,
				float x,
				int top,
				int y,
				int bottom,
				@NonNull Paint paint) {
		}

		@Override
		public void chooseHeight(CharSequence text, int start, int end,
				int spanstartv, int lineHeight,
				Paint.FontMetricsInt fm, TextPaint paint) {
			paint.getFontMetricsInt(fm);
		}

		@Override
		public void chooseHeight(CharSequence text, int start, int end,
				int spanstartv, int lineHeight, Paint.FontMetricsInt fm) {
		}
	}

	static class TokenizeCalculation implements Callable<Tokens> {
		private final String text;
		private final int revision;
		@NonNull
		private final OnTokenized onTokenized;

		public TokenizeCalculation(
				int revision,
				@NonNull String text,
				@NonNull OnTokenized onTokenized) {
			this.revision = revision;
			this.text = text;
			this.onTokenized = onTokenized;
		}

		@Override
		public Tokens call() {
			Tokens tokens = GlslLexer.lex(text);
			onTokenized.onTokens(revision, tokens, text);
			return tokens;
		}
	}

	static class TokenListUpdater {
		@NonNull
		private final OnTokenized onTokenized;
		@NonNull
		private final ExecutorService executor = Executors.newSingleThreadExecutor();
		@Nullable
		private FutureTask<Tokens> task;
		@Nullable
		private Tokens completedTokens;
		private int revision = -1;
		private int completedRevision = -1;

		public TokenListUpdater(@NonNull OnTokenized onTokenized) {
			this.onTokenized = onTokenized;
		}

		@Nullable
		public synchronized Tokens getCompletedTokens(int revision) {
			return revision == completedRevision ? completedTokens : null;
		}

		private synchronized void setCompleted(int revision, @NonNull Tokens tokens) {
			if (revision != this.revision) {
				return;
			}
			completedRevision = revision;
			completedTokens = tokens;
		}

		@NonNull
		public Tokens ensureUpdated(@NonNull CharSequence text, int revision) {
			FutureTask<Tokens> futureTask;
			synchronized (this) {
				if (task == null || revision != this.revision) {
					update(text, revision);
				}
				futureTask = task;
			}
			if (futureTask == null) {
				return NO_TOKENS;
			}
			try {
				Tokens tokens = futureTask.get();
				setCompleted(revision, tokens);
				return tokens;
			} catch (ExecutionException | InterruptedException e) {
				throw new RuntimeException(e);
			}
		}

		public void update(@NonNull CharSequence text, int revision) {
			FutureTask<Tokens> currentTask;
			synchronized (this) {
				if (revision == this.revision && task != null) {
					return;
				}
				currentTask = task;
				this.revision = revision;
				task = new FutureTask<>(new TokenizeCalculation(
						revision,
						text.toString(),
						(tokenRevision, tokens, tokenText) -> {
							setCompleted(tokenRevision, tokens);
							onTokenized.onTokens(tokenRevision, tokens, tokenText);
						}));
			}
			if (currentTask != null) {
				currentTask.cancel(false);
			}
			executor.submit(task);
		}

		public void shutdown() {
			if (task != null) {
				task.cancel(true);
				task = null;
			}
			executor.shutdownNow();
		}
	}
}

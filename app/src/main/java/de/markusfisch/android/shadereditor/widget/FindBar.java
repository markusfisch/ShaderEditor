package de.markusfisch.android.shadereditor.widget;

import android.content.Context;
import android.graphics.Rect;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.Process;
import android.text.Editable;
import android.text.TextWatcher;
import android.util.AttributeSet;
import android.util.TypedValue;
import android.view.KeyEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.ViewTreeObserver;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.appcompat.widget.PopupMenu;
import androidx.core.view.AccessibilityDelegateCompat;
import androidx.core.view.ViewCompat;
import androidx.core.view.accessibility.AccessibilityNodeInfoCompat;

import java.util.concurrent.Executor;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;

import de.markusfisch.android.shadereditor.R;
import de.markusfisch.android.shadereditor.editor.Document;
import de.markusfisch.android.shadereditor.editor.Search;
import de.markusfisch.android.shadereditor.editor.Text;
import de.markusfisch.android.shadereditor.view.SoftKeyboard;

/**
 * Find in the code shown, in the toolbar's place. What it shows is one
 * {@link State}, changed only through set(). The matches are counted off
 * the main thread, and a newer query or edit cancels the count. Closed, it
 * listens to nothing, so typing in the code costs it nothing.
 */
public class FindBar extends LinearLayout {
	// matches is null while they are counted; current is -1 for none and
	// Search.UNKNOWN while the count looks for it.
	record State(boolean open, boolean replacing,
			@NonNull Search.Query query, @Nullable Search.Matches matches,
			int current) {
		static final State CLOSED = new State(false, false,
				Search.Query.NONE, null, -1);

		State with(@Nullable Search.Matches matches, int current) {
			return new State(open, replacing, query, matches, current);
		}
	}

	private static final String QUERY = "find_query";
	private static final String QUERY_START = "find_query_start";
	private static final String QUERY_END = "find_query_end";
	private static final String IN_CODE = "find_in_code";
	private static final String MATCH_CASE = "find_match_case";
	private static final String WHOLE_WORD = "find_whole_word";
	private static final String REPLACING = "find_replacing";
	private static final String REPLACEMENT = "find_replacement";
	private static final String TYPING_REPLACEMENT = "find_typing_replacement";
	private static final String REPLACEMENT_START = "find_replacement_start";
	private static final String REPLACEMENT_END = "find_replacement_end";
	// In milliseconds.
	private static final long SAY_COUNT_DELAY = 1000;
	// The longest selection Find starts with.
	private static final int MAX_SELECTED = 200;
	private static final long FADE_IN = 100;

	private final Handler handler = new Handler(Looper.getMainLooper());
	private final Executor thread = new ThreadPoolExecutor(0, 1, 1,
			TimeUnit.SECONDS, new LinkedBlockingQueue<>(), task ->
			new Thread(() -> {
				Process.setThreadPriority(Process.THREAD_PRIORITY_BACKGROUND);
				task.run();
			}, "Find"));
	private final Document.Listener documentListener =
			new Document.Listener() {
				@Override
				public void onUpdate() {
					updated();
				}
			};
	private View row;
	private EditText field;
	private View replaceRow;
	private EditText replacement;
	// Shows the menu once the keyboard made room for it, or null.
	@Nullable
	private ViewTreeObserver.OnGlobalLayoutListener menuWaits;
	private TextView count;
	private View previous;
	private View next;
	private View menu;
	@NonNull
	private State state = State.CLOSED;
	@Nullable
	private CodeView code;
	@Nullable
	private Document document;
	@Nullable
	private View toolbar;
	// Where a query looks for its first match from: the caret when Find
	// opened, then where Next, Previous or a tap went.
	private int origin;
	private int revision;
	// Counts the counts started; a result of an older one is dropped.
	private volatile int counts;
	// Counts steps and taps; one cancels an older search behind.
	private volatile int moves;
	private boolean matchCase;
	private boolean wholeWord;
	@Nullable
	private Runnable openChanged;
	// The count of a query is said once typing paused, not per key.
	private final Runnable sayCount = this::sayCount;
	@Nullable
	private Search.Query said;
	// Whether the last count found matches, or none was counted since
	// Find opened: "No matches" is said once, when a query stops matching.
	private boolean matched;
	// A step right after an edit, as Replace makes, is said once the new
	// text is counted: the count it has is still of the old text.
	private boolean sayStep;

	public FindBar(Context context) {
		super(context);
	}

	public FindBar(Context context, @Nullable AttributeSet attrs) {
		super(context, attrs);
	}

	@Override
	protected void onFinishInflate() {
		super.onFinishInflate();
		row = findViewById(R.id.find_row);
		field = findViewById(R.id.find_field);
		// The field's state is the current match, read with the field; a
		// change of it is not told, as the count is said once typing
		// paused.
		ViewCompat.setAccessibilityDelegate(field,
				new AccessibilityDelegateCompat() {
					@Override
					public void onInitializeAccessibilityNodeInfo(
							@NonNull View host,
							@NonNull AccessibilityNodeInfoCompat info) {
						super.onInitializeAccessibilityNodeInfo(host, info);
						info.setStateDescription(spoken());
					}
				});
		replaceRow = findViewById(R.id.replace_row);
		replacement = findViewById(R.id.replace_field);
		findViewById(R.id.replace_one).setOnClickListener(v -> replace());
		findViewById(R.id.replace_all).setOnClickListener(v ->
				replaceAll());
		count = findViewById(R.id.find_count);
		previous = findViewById(R.id.find_previous);
		next = findViewById(R.id.find_next);
		findViewById(R.id.find_close).setOnClickListener(v -> close());
		previous.setOnClickListener(v -> step(false));
		next.setOnClickListener(v -> step(true));
		menu = findViewById(R.id.find_menu);
		menu.setOnClickListener(this::showMenu);
		field.addTextChangedListener(new TextWatcher() {
			@Override
			public void beforeTextChanged(CharSequence s, int start,
					int count, int after) {
			}

			@Override
			public void onTextChanged(CharSequence s, int start, int before,
					int count) {
			}

			@Override
			public void afterTextChanged(Editable s) {
				search();
			}
		});
		// The search key of an on-screen keyboard.
		field.setOnEditorActionListener((v, action, event) -> {
			step(true);
			return true;
		});
	}

	// Enter in the field goes to the next match, Shift+Enter to the one
	// before; in the replacement it replaces. Not left to the fields: one
	// tells its listener of the press and of the release, and takes
	// Shift+Enter as a line break.
	@Override
	public boolean dispatchKeyEvent(KeyEvent event) {
		int key = event.getKeyCode();
		boolean pressed = event.getAction() == KeyEvent.ACTION_DOWN;
		if (key == KeyEvent.KEYCODE_ESCAPE && state.open()) {
			// On the press, as a dialog does: the release of the key that
			// closed one can come here.
			if (pressed) {
				close();
			}
			return true;
		} else if ((key == KeyEvent.KEYCODE_ENTER ||
				key == KeyEvent.KEYCODE_NUMPAD_ENTER) &&
				(field.hasFocus() || replacement.hasFocus())) {
			if (pressed && field.hasFocus()) {
				step(!event.isShiftPressed());
			} else if (pressed && event.getRepeatCount() == 0) {
				replace();
			}
			return true;
		}
		return super.dispatchKeyEvent(event);
	}

	public boolean isOpen() {
		return state.open();
	}

	public void setOnOpenChanged(@Nullable Runnable changed) {
		openChanged = changed;
	}

	// So that a screen made again opens Find as it was.
	public void save(@NonNull Bundle state) {
		if (this.state.open()) {
			state.putString(QUERY, field.getText().toString());
			state.putInt(QUERY_START, field.getSelectionStart());
			state.putInt(QUERY_END, field.getSelectionEnd());
			state.putBoolean(IN_CODE, code != null && code.hasFocus());
			state.putBoolean(MATCH_CASE, matchCase);
			state.putBoolean(WHOLE_WORD, wholeWord);
			state.putBoolean(REPLACING, this.state.replacing());
			state.putString(REPLACEMENT, replacement.getText().toString());
			state.putBoolean(TYPING_REPLACEMENT, replacement.hasFocus());
			state.putInt(REPLACEMENT_START, replacement.getSelectionStart());
			state.putInt(REPLACEMENT_END, replacement.getSelectionEnd());
		}
	}

	public static boolean wasOpen(@Nullable Bundle state) {
		return state != null && state.containsKey(QUERY);
	}

	public void restore(@NonNull Bundle state, @NonNull CodeView code,
			@NonNull View toolbar) {
		matchCase = state.getBoolean(MATCH_CASE);
		wholeWord = state.getBoolean(WHOLE_WORD);
		replacement.setText(state.getString(REPLACEMENT));
		replacement.setSelection(state.getInt(REPLACEMENT_START),
				state.getInt(REPLACEMENT_END));
		// Not open yet, so this does not search.
		field.setText(state.getString(QUERY));
		// The keyboard comes back in the field that had it.
		open(code, toolbar, true, state.getBoolean(REPLACING),
				state.getBoolean(IN_CODE)
						? code
						: state.getBoolean(TYPING_REPLACEMENT)
						? replacement
						: field);
		// Typing goes on where it was.
		field.setSelection(state.getInt(QUERY_START), state.getInt(QUERY_END));
	}

	// Typing stays where it is.
	public void showReplace() {
		if (state.open() && !state.replacing()) {
			set(new State(true, true, state.query(), state.matches(),
					state.current()));
		}
	}

	@Override
	protected void onDetachedFromWindow() {
		// The document can outlive this screen.
		++counts;
		listen(null);
		super.onDetachedFromWindow();
	}

	// Starts with the selection when it is short and in one line; else with
	// the last query.
	public void open(@NonNull CodeView code, @NonNull View toolbar) {
		open(code, toolbar, false, false, field);
	}

	// Opens as it was if again, else as open says. typing gets the focus,
	// and the keyboard if it is a field of the bar.
	private void open(@NonNull CodeView code, @NonNull View toolbar,
			boolean again, boolean replacing, @NonNull View typing) {
		if (state.open()) {
			field.requestFocus();
			field.selectAll();
			return;
		}
		this.code = code;
		this.toolbar = toolbar;
		code.setOnDocumentShown(this::documentShown);
		listen(code.getDocument());
		Document.Selection selection = document.selection();
		origin = selection.start();
		String selected = selection.isEmpty() ||
				selection.end() - selection.start() > MAX_SELECTED
				? null
				: document.text().substring(selection.start(),
						selection.end());
		state = new State(true, replacing, Search.Query.NONE, null, -1);
		matched = true;
		if (again) {
			// The caret stays, be it on a match or not.
			Search.Query query = query();
			boolean current = Search.isMatch(document.text(), query, origin,
					selection.end());
			set(new State(true, replacing, query, null,
					current ? origin : -1));
			count();
			if (current) {
				code.showFound();
			}
		} else if (selected != null && selected.indexOf('\n') < 0) {
			field.setText(selected);
		} else {
			search();
		}
		field.selectAll();
		setPadding(toolbar.getPaddingLeft(), toolbar.getPaddingTop(),
				toolbar.getPaddingRight(), getPaddingBottom());
		// Not laid out yet when the screen was made again.
		if (toolbar.getHeight() > 0) {
			row.setMinimumHeight(toolbar.getHeight() -
					toolbar.getPaddingTop());
		}
		swap(toolbar, this);
		// The keys of a keyboard go there from now on.
		typing.requestFocus();
		if (typing != code) {
			showKeyboardWithFocus(typing);
		}
		if (openChanged != null) {
			openChanged.run();
		}
	}

	// The current match stays selected in the code, which takes the focus.
	public void close() {
		if (!state.open()) {
			return;
		}
		++counts;
		boolean typing = (field.hasFocus() || replacement.hasFocus()) &&
				SoftKeyboard.isOpen(this);
		set(State.CLOSED);
		if (openChanged != null) {
			openChanged.run();
		}
		CodeView shown = code;
		listen(null);
		code = null;
		if (shown != null) {
			shown.setOnDocumentShown(null);
			shown.setFound(Search.Query.NONE, null);
			if (typing) {
				SoftKeyboard.show(getContext(), shown);
			} else {
				shown.requestFocus();
			}
		}
		if (toolbar != null) {
			swap(this, toolbar);
		}
	}

	private void set(@NonNull State state) {
		this.state = state;
		render();
	}

	private void render() {
		if (code != null) {
			code.setFound(state.open() ? state.query() : Search.Query.NONE,
					state.matches());
		}
		Search.Matches matches = state.matches();
		boolean none = state.query().isEmpty() ||
				(matches != null && matches.count() == 0);
		previous.setEnabled(!none);
		next.setEnabled(!none);
		count.setText(countText());
		removeCallbacks(sayCount);
		if (matches != null && field.hasFocus() &&
				!state.query().isEmpty() && !state.query().equals(said)) {
			postDelayed(sayCount, SAY_COUNT_DELAY);
		}
		boolean replacing = state.replacing();
		replaceRow.setVisibility(replacing ? VISIBLE : GONE);
		// Tab goes from the query to the replacement, then to the buttons.
		field.setNextFocusForwardId(replacing ? R.id.replace_field : NO_ID);
		// Hidden, it links nowhere, or Shift+Tab would go back to it.
		replacement.setNextFocusForwardId(!replacing
				? NO_ID
				: none
				? R.id.find_menu
				: R.id.find_previous);
		menu.setNextFocusForwardId(replacing ? R.id.replace_one : NO_ID);
	}

	private void sayCount() {
		Search.Matches matches = state.matches();
		// None is said at once, when the query stops matching.
		if (matches == null || matches.count() == 0 || !field.hasFocus()) {
			return;
		}
		said = state.query();
		announceForAccessibility(getContext().getString(
				R.string.a11y_find_matches, total(matches)));
	}

	@NonNull
	private String total(@NonNull Search.Matches matches) {
		return matches.more()
				? getContext().getString(R.string.find_many)
				: String.valueOf(matches.count());
	}

	@NonNull
	private String countText() {
		Search.Matches matches = state.matches();
		if (state.query().isEmpty()) {
			return "";
		} else if (matches == null) {
			return getContext().getString(R.string.find_counting);
		}
		int index = state.current() >= 0
				? matches.indexOf(state.current())
				: -1;
		return matches.count() == 0 || index >= 0
				? getContext().getString(R.string.find_count, index + 1,
				total(matches))
				: total(matches);
	}

	// What TalkBack says of the current match, or of none; null while
	// that is not known.
	@Nullable
	private String spoken() {
		Search.Matches matches = state.matches();
		if (state.query().isEmpty() || matches == null) {
			return null;
		} else if (matches.count() == 0) {
			return getContext().getString(R.string.a11y_find_none);
		}
		int index = state.current() >= 0
				? matches.indexOf(state.current())
				: -1;
		return index < 0 || document == null
				? null
				: getContext().getString(R.string.a11y_find_match, index + 1,
				total(matches), document.text().lineOf(
						state.current()) + 1);
	}

	@NonNull
	private Search.Query query() {
		return new Search.Query(field.getText().toString(), matchCase,
				wholeWord);
	}

	// The query changed: the match from origin on is shown at once when
	// it is near, and the count goes on in the background.
	private void search() {
		if (!state.open() || document == null) {
			return;
		}
		Search.Query query = query();
		int at = Search.next(document.text(), query, origin,
				Search.MAIN_CHARS, Search.Cancel.NEVER);
		sayStep = false;
		set(new State(true, state.replacing(), query, null, at));
		if (at >= 0) {
			select(at, query);
		}
		count();
	}

	// Off the main thread; a newer count drops this one.
	private void count() {
		int counted = ++counts;
		if (document == null || state.query().isEmpty()) {
			return;
		}
		Text text = document.text();
		Search.Query query = state.query();
		thread.execute(() -> {
			Search.Matches matches = Search.all(text, query,
					() -> counted != counts);
			if (matches != null) {
				handler.post(() -> counted(counted, matches));
			}
		});
	}

	private void counted(int counted, @NonNull Search.Matches matches) {
		if (counted != counts || document == null ||
				matches.text() != document.text()) {
			return;
		}
		int current = state.current();
		boolean find = current == Search.UNKNOWN;
		if (find) {
			current = following(matches, origin);
		}
		boolean none = matches.count() == 0 && matched;
		matched = matches.count() > 0;
		set(state.with(matches, current));
		if (find && current >= 0) {
			select(current, matches.query());
		} else if (find && current == Search.UNKNOWN) {
			findBehind(true, origin, matches.query(), false);
		}
		String spoken = none || sayStep ? spoken() : null;
		sayStep = false;
		if (none) {
			said = matches.query();
		}
		if (spoken != null) {
			announceForAccessibility(spoken);
		}
	}

	private void step(boolean forward) {
		if (document == null || state.query().isEmpty()) {
			return;
		}
		++moves;
		Document.Selection selection = document.selection();
		int from = forward ? selection.end() : selection.start();
		Search.Query query = state.query();
		Search.Matches matches = state.matches();
		Text text = document.text();
		int at;
		if (matches == null || matches.text() != text) {
			at = forward
					? Search.next(text, query, from, Search.MAIN_CHARS,
					Search.Cancel.NEVER)
					: Search.previous(text, query, from, Search.MAIN_CHARS,
					Search.Cancel.NEVER);
		} else if (forward) {
			at = following(matches, from);
		} else {
			int i = matches.after(from) - 1;
			at = i >= 0 && !(i == matches.count() - 1 && matches.more())
					? matches.start(i)
					: matches.more()
					? Search.previous(text, query, from, Search.MAIN_CHARS,
					Search.Cancel.NEVER)
					: matches.count() == 0
					? -1
					: matches.start(matches.count() - 1);
		}
		if (at == Search.UNKNOWN) {
			findBehind(forward, from, query, true);
		} else if (at >= 0) {
			stepped(at, query);
		}
	}

	private void stepped(int at, @NonNull Search.Query query) {
		origin = at;
		set(state.with(state.matches(), at));
		select(at, query);
		Search.Matches matches = state.matches();
		sayStep = matches == null || matches.text() != document.text();
		String spoken = sayStep ? null : spoken();
		if (spoken != null) {
			announceForAccessibility(spoken);
		}
	}

	// Without a current match, it only goes to the next.
	private void replace() {
		if (document == null || state.query().isEmpty()) {
			return;
		}
		Document.Selection selection = document.selection();
		int current = state.current();
		if (current >= 0 && selection.start() == current &&
				selection.end() == current + state.query().text().length()) {
			document.replace(selection.start(), selection.end(),
					Text.of(replacement.getText()));
		}
		step(true);
	}

	// A complete count of the text shown is used as it is, so the main
	// thread reads the text again only when there is none.
	private void replaceAll() {
		if (document == null || state.query().isEmpty()) {
			return;
		}
		Text text = document.text();
		Search.Matches matches = state.matches();
		if (matches == null || matches.text() != text || matches.more() ||
				!matches.query().equals(state.query())) {
			matches = Search.all(text, state.query(), Integer.MAX_VALUE,
					() -> false);
		}
		Text with = Text.of(replacement.getText());
		// Asked before the new text is built, which memory may not hold.
		if (code == null || matches.count() == 0 ||
				!document.mayGrow(matches.count() * (Document.bytes(with) -
						Document.bytes(Text.of(state.query().text()))))) {
			return;
		}
		Search.Replace all = Search.replaceAll(matches,
				with.toString());
		int caret = Search.afterReplaceAll(matches, with.length(),
				document.selection().start());
		document.beginBatch();
		document.replace(all.from(), all.to(), all.text());
		document.select(caret, caret);
		document.endBatch();
		code.showFound();
	}

	// Returns the first match at or after offset, round the end.
	private int following(@NonNull Search.Matches matches, int offset) {
		int i = matches.after(offset);
		if (i < matches.count()) {
			return matches.start(i);
		} else if (matches.more()) {
			return Search.next(matches.text(), matches.query(), offset,
					Search.MAIN_CHARS, Search.Cancel.NEVER);
		}
		return matches.count() > 0 ? matches.start(0) : -1;
	}

	// Off the main thread, for what it did not reach; a newer move or count
	// drops this.
	private void findBehind(boolean forward, int from,
			@NonNull Search.Query query, boolean stepped) {
		Text text = document.text();
		int moved = moves;
		int counted = counts;
		Search.Cancel cancel = () -> moved != moves || counted != counts;
		thread.execute(() -> {
			int at = forward
					? Search.next(text, query, from, Integer.MAX_VALUE, cancel)
					: Search.previous(text, query, from, Integer.MAX_VALUE,
					cancel);
			handler.post(() -> {
				if (at < 0 || cancel.cancelled()) {
					return;
				} else if (stepped) {
					stepped(at, query);
				} else {
					set(state.with(state.matches(), at));
					select(at, query);
				}
			});
		});
	}

	private void select(int at, @NonNull Search.Query query) {
		if (document == null || code == null) {
			return;
		}
		document.select(at, at + query.text().length());
		code.showFound();
	}

	// The text or the selection changed. An edit counts again; the match
	// that is selected is the current one, also after an Undo.
	private void updated() {
		if (document == null) {
			return;
		}
		Document.Selection selection = document.selection();
		int current = state.current();
		if (document.revision() != revision || selection.start() != current ||
				selection.end() != current + state.query().text().length()) {
			origin = selection.start();
			++moves;
			current = Search.isMatch(document.text(), state.query(), origin,
					selection.end()) ? origin : -1;
		}
		if (document.revision() != revision) {
			revision = document.revision();
			// The count shown stays until the new one replaces it.
			set(state.with(state.matches(), current));
			count();
		} else if (current != state.current()) {
			set(state.with(state.matches(), current));
		}
	}

	// Another document is shown: its matches are counted, and none is
	// current until the arrows go to one.
	private void documentShown() {
		if (code == null) {
			return;
		}
		listen(code.getDocument());
		origin = document.selection().start();
		set(state.with(null, -1));
		count();
	}

	private void listen(@Nullable Document document) {
		if (this.document != null) {
			this.document.removeListener(documentListener);
		}
		this.document = document;
		if (document != null) {
			revision = document.revision();
			document.addListener(documentListener);
		}
	}

	// The entries are options, not typing: where a keyboard open for a
	// field leaves the menu too little room, as a docked one in landscape
	// does, the keyboard makes room for it first and comes back when the
	// menu closes. Where the menu fits, as in portrait, the keyboard stays.
	private void showMenu(@NonNull View anchor) {
		View typing = field.hasFocus()
				? field
				: replacement.hasFocus() ? replacement : null;
		if (typing == null || !SoftKeyboard.isOpen(this) ||
				menuFits(anchor)) {
			showMenu(anchor, false);
			return;
		}
		SoftKeyboard.hide(getContext(), typing);
		// Shown once the window has the room, as layout tells; a second
		// tap meanwhile waits for the same.
		ViewTreeObserver observer = getViewTreeObserver();
		if (menuWaits != null) {
			observer.removeOnGlobalLayoutListener(menuWaits);
		}
		menuWaits = new ViewTreeObserver.OnGlobalLayoutListener() {
			@Override
			public void onGlobalLayout() {
				if (SoftKeyboard.isOpen(FindBar.this)) {
					return;
				}
				getViewTreeObserver().removeOnGlobalLayoutListener(this);
				menuWaits = null;
				if (state.open() && isAttachedToWindow()) {
					showMenu(anchor, true);
				}
			}
		};
		observer.addOnGlobalLayoutListener(menuWaits);
	}

	// Return whether the menu fits in the room the popup gets: what the
	// window shows below anchor, which an open keyboard shortens.
	private boolean menuFits(@NonNull View anchor) {
		Rect shown = new Rect();
		anchor.getWindowVisibleDisplayFrame(shown);
		int[] at = new int[2];
		anchor.getLocationOnScreen(at);
		int room = shown.bottom - at[1] - anchor.getHeight();
		float dp = getResources().getDisplayMetrics().density;
		TypedValue value = new TypedValue();
		// What AppCompat's dropdownListPreferredItemHeight, the height of
		// an entry, is.
		float entry = getContext().getTheme().resolveAttribute(
				androidx.appcompat.R.attr.listPreferredItemHeightSmall,
				value, true)
				? value.getDimension(getResources().getDisplayMetrics())
				: 48 * dp;
		// The entries, and the list's padding above and below them.
		int entries = errorsButton() != null ? 4 : 3;
		return entries * entry + 16 * dp <= room;
	}

	@Nullable
	private View errorsButton() {
		View errors = toolbar != null
				? toolbar.findViewById(R.id.show_errors)
				: null;
		return errors != null && errors.getVisibility() == VISIBLE
				? errors
				: null;
	}

	// Show the menu; with sentAway, the keyboard comes back when it
	// closes.
	private void showMenu(@NonNull View anchor, boolean sentAway) {
		boolean[] typeOn = {sentAway};
		PopupMenu popup = new PopupMenu(getContext(), anchor);
		popup.getMenu().add(0, R.string.match_case, 0, R.string.match_case)
				.setCheckable(true).setChecked(matchCase);
		popup.getMenu().add(0, R.string.whole_word, 0, R.string.whole_word)
				.setCheckable(true).setChecked(wholeWord);
		popup.getMenu().add(0, R.string.replace, 0, R.string.replace)
				.setCheckable(true).setChecked(state.replacing());
		// The toolbar's error button stands in its place, so the list of
		// errors stays one tap away while Find is open.
		View errors = errorsButton();
		if (errors != null) {
			popup.getMenu().add(1, R.string.show_errors, 1,
					R.string.show_errors);
		}
		popup.setOnMenuItemClickListener(item -> {
			int id = item.getItemId();
			if (id == R.string.show_errors) {
				// Their list opens in place of typing.
				typeOn[0] = false;
				errors.performClick();
				return true;
			} else if (id == R.string.replace) {
				boolean replacing = !state.replacing();
				// Asked before the row goes, which drops its focus.
				boolean leaves = replacement.hasFocus();
				set(new State(true, replacing, state.query(),
						state.matches(), state.current()));
				if (replacing) {
					SoftKeyboard.show(getContext(), replacement);
				} else if (leaves) {
					SoftKeyboard.show(getContext(), field);
				}
				return true;
			} else if (id == R.string.match_case) {
				matchCase = !matchCase;
			} else {
				wholeWord = !wholeWord;
			}
			search();
			return true;
		});
		popup.setOnDismissListener(menu -> {
			if (typeOn[0] && state.open()) {
				showKeyboardWithFocus(replacement.hasFocus()
						? replacement
						: field);
			}
		});
		popup.show();
	}

	// Show the keyboard for view once the window has the focus back from
	// the menu: before that, the request is dropped.
	private void showKeyboardWithFocus(@NonNull View view) {
		if (hasWindowFocus()) {
			SoftKeyboard.show(getContext(), view);
			return;
		}
		getViewTreeObserver().addOnWindowFocusChangeListener(
				new ViewTreeObserver.OnWindowFocusChangeListener() {
					@Override
					public void onWindowFocusChanged(boolean hasFocus) {
						if (!hasFocus) {
							return;
						}
						getViewTreeObserver()
								.removeOnWindowFocusChangeListener(this);
						if (state.open() && view.isShown()) {
							SoftKeyboard.show(getContext(), view);
						}
					}
				});
	}

	// Puts in in the place of out and fades its content in. At once, so
	// that a key typed right after Ctrl+F goes to the field and not over
	// the selection in the code.
	private static void swap(@NonNull View out, @NonNull View in) {
		out.setVisibility(GONE);
		in.setVisibility(VISIBLE);
		ViewGroup content = (ViewGroup) in;
		for (int i = content.getChildCount(); i-- > 0; ) {
			View child = content.getChildAt(i);
			child.setAlpha(0);
			child.animate().alpha(1).setDuration(FADE_IN);
		}
	}
}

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
	record State(boolean open, @NonNull Search.Query query,
			@Nullable Search.Matches matches, int current) {
		static final State CLOSED = new State(false, Search.Query.NONE,
				null, -1);

		State with(@Nullable Search.Matches matches, int current) {
			return new State(open, query, matches, current);
		}
	}

	private static final String QUERY = "find_query";
	private static final String QUERY_START = "find_query_start";
	private static final String QUERY_END = "find_query_end";
	private static final String IN_CODE = "find_in_code";
	private static final String MATCH_CASE = "find_match_case";
	private static final String WHOLE_WORD = "find_whole_word";
	// In milliseconds.
	private static final long SAY_COUNT_DELAY = 1000;
	// The lines the main thread reads per keystroke for the match to
	// show at once: about a few screens. Further on, the count finds it.
	private static final int MAIN_LINES = 200;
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
	// Shows the menu once the keyboard made room for it, or null.
	@Nullable
	private ViewTreeObserver.OnGlobalLayoutListener menuWaits;
	private TextView count;
	private View previous;
	private View next;
	@NonNull
	private State state = State.CLOSED;
	@Nullable
	private CodeView code;
	@Nullable
	private Document document;
	@Nullable
	private View toolbar;
	// Where a query looks for its first match from: the caret when Find
	// opened, then the match shown, so that typing narrows from there.
	private int origin;
	private int revision;
	// Counts the counts started; a result of an older one is dropped.
	private volatile int counts;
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
		count = findViewById(R.id.find_count);
		previous = findViewById(R.id.find_previous);
		next = findViewById(R.id.find_next);
		findViewById(R.id.find_close).setOnClickListener(v -> close());
		previous.setOnClickListener(v -> step(false));
		next.setOnClickListener(v -> step(true));
		findViewById(R.id.find_menu).setOnClickListener(this::showMenu);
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
	// before. Not left to the field: that tells its listener of the press
	// and of the release, and takes Shift+Enter as a line break.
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
				key == KeyEvent.KEYCODE_NUMPAD_ENTER) && field.hasFocus()) {
			if (pressed) {
				step(!event.isShiftPressed());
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
		}
	}

	public static boolean wasOpen(@Nullable Bundle state) {
		return state != null && state.containsKey(QUERY);
	}

	public void restore(@NonNull Bundle state, @NonNull CodeView code,
			@NonNull View toolbar) {
		matchCase = state.getBoolean(MATCH_CASE);
		wholeWord = state.getBoolean(WHOLE_WORD);
		// Not open yet, so this does not search.
		field.setText(state.getString(QUERY));
		open(code, toolbar, true, state.getBoolean(IN_CODE) ? code : field);
		// Typing goes on where it was.
		field.setSelection(state.getInt(QUERY_START), state.getInt(QUERY_END));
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
		open(code, toolbar, false, field);
	}

	// Opens as it was if again, else as open says. typing gets the focus,
	// and the keyboard if it is the field.
	private void open(@NonNull CodeView code, @NonNull View toolbar,
			boolean again, @NonNull View typing) {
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
		state = new State(true, Search.Query.NONE, null, -1);
		matched = true;
		if (again) {
			// The caret stays, be it on a match or not.
			Search.Query query = query();
			boolean current = selection.end() ==
					origin + query.text().length() &&
					Search.next(document.text(), query, origin, 1) == origin;
			set(new State(true, query, null,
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
		setPadding(getPaddingLeft(), toolbar.getPaddingTop(),
				getPaddingRight(), getPaddingBottom());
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
		boolean typing = field.hasFocus() && SoftKeyboard.isOpen(this);
		set(State.CLOSED);
		if (openChanged != null) {
			openChanged.run();
		}
		CodeView shown = code;
		listen(null);
		code = null;
		if (shown != null) {
			shown.setOnDocumentShown(null);
			shown.setFound(Search.Query.NONE);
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
			code.setFound(state.open() ? state.query() : Search.Query.NONE);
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
		int at = Search.next(document.text(), query, origin, MAIN_LINES);
		if (at >= 0) {
			select(at, query);
		}
		set(new State(true, query, null, at));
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
		if (current == Search.UNKNOWN) {
			current = following(matches, origin);
			if (current >= 0) {
				select(current, matches.query());
			}
		}
		boolean none = matches.count() == 0 && matched;
		matched = matches.count() > 0;
		set(state.with(matches, current));
		if (none) {
			said = matches.query();
			announceForAccessibility(spoken());
		}
	}

	private void step(boolean forward) {
		if (document == null || state.query().isEmpty()) {
			return;
		}
		Document.Selection selection = document.selection();
		Search.Query query = state.query();
		Search.Matches matches = state.matches();
		Text text = document.text();
		int at;
		if (matches == null || matches.text() != text) {
			at = forward
					? Search.next(text, query, selection.end(),
					Integer.MAX_VALUE)
					: Search.previous(text, query, selection.start());
		} else if (forward) {
			at = following(matches, selection.end());
		} else {
			int i = matches.after(selection.start()) - 1;
			at = i >= 0 && !(i == matches.count() - 1 && matches.more())
					? matches.start(i)
					: matches.more() || matches.count() == 0
					? Search.previous(text, query, selection.start())
					: matches.start(matches.count() - 1);
		}
		if (at < 0) {
			return;
		}
		select(at, query);
		origin = at;
		set(state.with(state.matches(), at));
		String spoken = spoken();
		if (spoken != null) {
			announceForAccessibility(spoken);
		}
	}

	// Returns the first match at or after offset, round the end.
	private int following(@NonNull Search.Matches matches, int offset) {
		int i = matches.after(offset);
		if (i < matches.count()) {
			return matches.start(i);
		} else if (matches.more()) {
			return Search.next(matches.text(), matches.query(), offset,
					Integer.MAX_VALUE);
		}
		return matches.count() > 0 ? matches.start(0) : -1;
	}

	private void select(int at, @NonNull Search.Query query) {
		if (document == null || code == null) {
			return;
		}
		origin = at;
		document.select(at, at + query.text().length());
		code.showFound();
	}

	// The text or the selection changed. An edit counts again; a caret
	// moved off the current match leaves none current.
	private void updated() {
		if (document == null) {
			return;
		}
		Document.Selection selection = document.selection();
		int current = state.current();
		int length = state.query().text().length();
		if (selection.start() != current ||
				selection.end() != current + length) {
			current = -1;
			origin = selection.start();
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

	// The entries are options, not typing: where a keyboard open for the
	// field leaves the menu too little room, as a docked one in landscape
	// does, the keyboard makes room for it first and comes back when the
	// menu closes. Where the menu fits, as in portrait, the keyboard stays.
	private void showMenu(@NonNull View anchor) {
		if (!field.hasFocus() || !SoftKeyboard.isOpen(this) ||
				menuFits(anchor)) {
			showMenu(anchor, false);
			return;
		}
		SoftKeyboard.hide(getContext(), field);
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
		int entries = errorsButton() != null ? 3 : 2;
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
				showKeyboardWithFocus(field);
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

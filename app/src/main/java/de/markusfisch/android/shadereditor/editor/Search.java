package de.markusfisch.android.shadereditor.editor;

import java.util.Arrays;

// A query holds no line break, so every match is inside one line. Matches do
// not overlap. It only reads immutable texts, so it runs on any thread.
public final class Search {
	// A text with more is told as having more.
	public static final int MAX = 10_000;
	// next or previous stopped before it was done.
	public static final int UNKNOWN = -2;
	// The characters a search on the main thread may read.
	public static final int MAIN_CHARS = 20_000;

	// The characters all reads between two looks at cancel.
	private static final int SLICE = 4_096;
	// What getting to a line costs, in characters.
	private static final int LINE = 32;

	public record Query(String text, boolean matchCase, boolean wholeWord) {
		public static final Query NONE = new Query("", false, false);

		public boolean isEmpty() {
			return text.isEmpty() || text.indexOf('\n') > -1;
		}
	}

	public record Replace(int from, int to, Text text, int caret) {
		// False when document refuses it, which changes nothing.
		public boolean in(Document document) {
			document.beginBatch();
			boolean replaced = document.replace(from, to, text);
			if (replaced) {
				document.select(caret, caret);
			}
			document.endBatch();
			return replaced;
		}
	}

	public interface Cancel {
		Cancel NEVER = () -> false;

		boolean cancelled();
	}

	// At most MAX from the start of the text, and whether there are more.
	public static final class Matches {
		private final Text text;
		private final Query query;
		private final int[] starts;
		private final boolean more;

		private Matches(Text text, Query query, int[] starts, boolean more) {
			this.text = text;
			this.query = query;
			this.starts = starts;
			this.more = more;
		}

		public Text text() {
			return text;
		}

		public Query query() {
			return query;
		}

		public int count() {
			return starts.length;
		}

		public boolean more() {
			return more;
		}

		public int start(int i) {
			return starts[i];
		}

		// -1 when none kept does.
		public int indexOf(int offset) {
			int i = Arrays.binarySearch(starts, offset);
			return i < 0 ? -1 : i;
		}

		// The first kept at or after offset, or count() when none is.
		public int after(int offset) {
			int i = Arrays.binarySearch(starts, offset);
			return i < 0 ? -i - 1 : i;
		}
	}

	private Search() {
	}

	// At most MAX; null when cancel stopped it.
	public static Matches all(Text text, Query query, Cancel cancel) {
		return all(text, query, 0, cancel);
	}

	// From from on, the start of the text or the end of a match.
	private static Matches all(Text text, Query query, int from,
			Cancel cancel) {
		if (query.isEmpty()) {
			return new Matches(text, query, new int[0], false);
		}
		int[] starts = new int[16];
		int count = 0;
		int length = query.text().length();
		int read = SLICE;
		int first = text.lineOf(from);
		for (int n = first, lines = text.lineCount(),
				offset = text.lineStart(first); n < lines; ++n) {
			String line = text.line(n);
			// A long line is read in slices to look at cancel in between.
			for (int start = Math.max(0, from - offset), next = start;
					start <= line.length(); start += SLICE) {
				if (read >= SLICE) {
					if (cancel.cancelled()) {
						return null;
					}
					read = 0;
				}
				int to = start + SLICE;
				read += Math.min(to, line.length() + 1) - start;
				for (int at; (at = inLine(line, Math.max(start, next), to,
						query)) > -1; next = at + length) {
					if (count == MAX) {
						return new Matches(text, query, starts, true);
					} else if (count == starts.length) {
						starts = Arrays.copyOf(starts,
								Math.min(MAX, count * 2));
					}
					starts[count++] = offset + at;
				}
			}
			offset += line.length() + 1;
		}
		return new Matches(text, query, Arrays.copyOf(starts, count), false);
	}

	// One change from the first match to the end of the last, so it is one
	// step of undo; null when there is no match or cancel stopped it. caret
	// keeps its place, or goes to the start of the match it is in.
	public static Replace replaceAll(Text text, Query query, String with,
			int caret, Cancel cancel) {
		// Longer than this, the document refuses it, so the rest need not
		// be built.
		long most = Math.max(Document.MAX_BYTES, Document.bytes(text));
		int length = query.text().length();
		int first = -1;
		int end = 0;
		int moved = 0;
		StringBuilder sb = new StringBuilder();
		Matches matches;
		do {
			matches = all(text, query, end, cancel);
			if (matches == null) {
				return null;
			}
			for (int i = 0; i < matches.count() && sb.length() <= most; ++i) {
				int start = matches.start(i);
				if (first < 0) {
					first = end = start;
				}
				sb.append(text.substring(end, start)).append(with);
				end = start + length;
				if (end <= caret) {
					moved += with.length() - length;
				} else if (start < caret) {
					caret = start;
				}
			}
		} while (matches.more() && sb.length() <= most);
		return first < 0
				? null
				: new Replace(first, end, Text.of(sb), caret + moved);
	}

	public static boolean isMatch(Text text, Query query, int start,
			int end) {
		return !query.isEmpty() && end - start == query.text().length() &&
				next(text, query, start, MAIN_CHARS, Cancel.NEVER) == start;
	}

	// -1 when there is none.
	public static int inLine(String line, int from, Query query) {
		return inLine(line, from, Integer.MAX_VALUE, query);
	}

	// The first that starts before to; -1 when there is none.
	public static int inLine(String line, int from, int to, Query query) {
		if (query.isEmpty()) {
			return -1;
		}
		String q = query.text();
		int length = q.length();
		boolean anyCase = !query.matchCase();
		char lower = anyCase ? Character.toLowerCase(q.charAt(0)) : q.charAt(0);
		char upper = anyCase ? Character.toUpperCase(q.charAt(0)) : lower;
		for (int at = Math.max(0, from),
				last = Math.min(line.length() - length, to - 1);
				at <= last; ++at) {
			char c = line.charAt(at);
			if ((c != lower && c != upper) ||
					!line.regionMatches(anyCase, at, q, 0, length)) {
				continue;
			}
			if (!query.wholeWord() || isWhole(line, at, at + length)) {
				return at;
			}
		}
		return -1;
	}

	// From the start after the end; -1 when the text has none, UNKNOWN when
	// none is found within chars characters or cancel stopped it.
	public static int next(Text text, Query query, int offset, int chars,
			Cancel cancel) {
		if (query.isEmpty()) {
			return -1;
		}
		int count = text.lineCount();
		int first = text.lineOf(offset);
		int column = offset - text.lineStart(first);
		long read = 0;
		for (int i = 0; i <= count; ++i) {
			int n = (first + i) % count;
			String line = text.line(n);
			read += line.length() + LINE;
			if (read > chars || cancel.cancelled()) {
				return UNKNOWN;
			}
			// Start at the line boundary so matches agree with all()
			// even when the caret is inside a match.
			int at = inLine(line, 0, query);
			while (i == 0 && at >= 0 && at < column) {
				at = inLine(line, at + query.text().length(), query);
			}
			if (at > -1 && (i < count || at < column)) {
				return text.lineStart(n) + at;
			}
		}
		return -1;
	}

	// From the end before the start; as next otherwise.
	public static int previous(Text text, Query query, int offset, int chars,
			Cancel cancel) {
		if (query.isEmpty()) {
			return -1;
		}
		int count = text.lineCount();
		int first = text.lineOf(offset);
		int column = offset - text.lineStart(first);
		int length = query.text().length();
		long read = 0;
		for (int i = 0; i <= count; ++i) {
			int n = ((first - i) % count + count) % count;
			String line = text.line(n);
			read += line.length() + LINE;
			if (read > chars || cancel.cancelled()) {
				return UNKNOWN;
			}
			int last = -1;
			for (int at = inLine(line, 0, query);
					at > -1 && (i > 0 || at < column);
					at = inLine(line, at + length, query)) {
				if (i < count || at >= column) {
					last = at;
				}
			}
			if (last > -1) {
				return text.lineStart(n) + last;
			}
		}
		return -1;
	}

	// No letter, digit or _ right before or after it.
	private static boolean isWhole(String line, int from, int to) {
		return (from == 0 || !isWordChar(line.charAt(from - 1))) &&
				(to == line.length() || !isWordChar(line.charAt(to)));
	}

	private static boolean isWordChar(char c) {
		return c == '_' || Character.isLetterOrDigit(c);
	}
}

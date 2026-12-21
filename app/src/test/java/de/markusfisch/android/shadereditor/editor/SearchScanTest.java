package de.markusfisch.android.shadereditor.editor;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.Random;

// Whatever the lines look like, the searches find what a naive search finds.
public class SearchScanTest {
	private static final Search.Cancel GO_ON = Search.Cancel.NEVER;

	@Test
	public void findWhatANaiveSearchFinds() {
		for (int seed = 0; seed < 40; ++seed) {
			Random random = new Random(seed);
			// Every other text is short enough for the main thread.
			boolean small = seed % 2 == 1;
			String s = text(random, small ? 3 : 40);
			s = small ? s.substring(0, Math.min(s.length(), 150)) : s;
			Text text = Text.of(s);
			for (String q : new String[]{"a", "aa", "ab", "abab", "Ab"}) {
				Search.Query query = new Search.Query(q, random.nextBoolean(),
						random.nextBoolean());
				List<Integer> matches = naive(s, query);
				Search.Matches all = Search.all(text, query, GO_ON);
				assertEquals(matches.size() > Search.MAX, all.more());
				for (int i = 0; i < all.count(); ++i) {
					assertEquals((int) matches.get(i), all.start(i));
				}
				for (int i = 0; i < 10; ++i) {
					int at = random.nextInt(s.length() + 1);
					int n = matches.size();
					int after = 0;
					while (after < n && matches.get(after) < at) {
						++after;
					}
					int next = n == 0 ? -1 : matches.get(after % n);
					int previous = n == 0
							? -1
							: matches.get((after + n - 1) % n);
					assertEquals(next, Search.next(text, query, at,
							Integer.MAX_VALUE, GO_ON));
					assertEquals(previous, Search.previous(text, query, at,
							Integer.MAX_VALUE, GO_ON));
					int near = Search.next(text, query, at, Search.MAIN_CHARS,
							GO_ON);
					assertTrue(near == next ||
							(!small && near == Search.UNKNOWN));
					near = Search.previous(text, query, at, Search.MAIN_CHARS,
							GO_ON);
					assertTrue(near == previous ||
							(!small && near == Search.UNKNOWN));
				}
			}
		}
	}

	@Test
	public void theCountLooksAtCancelAsOftenInLongLinesAsInManyShortOnes() {
		for (String s : new String[]{"\n".repeat(100_000),
				"a".repeat(200_000)}) {
			int[] looks = {0};
			Search.all(Text.of(s), new Search.Query("b", false, false), () -> {
				++looks[0];
				return false;
			});
			assertTrue(s.length() + " " + looks[0],
					looks[0] >= s.length() / 10_000 &&
							looks[0] <= s.length() / 1_000);
		}
	}

	// Lines of every shape mixed: runs of empty lines, the same letter
	// over and over, words at both ends, and now and then a very long one.
	private static String text(Random random, int lines) {
		StringBuilder sb = new StringBuilder();
		for (int i = 0; i < lines; ++i) {
			switch (random.nextInt(6)) {
				case 0 -> sb.append("\n".repeat(random.nextInt(3_000)));
				case 1 -> sb.append("a".repeat(1 + random.nextInt(
						random.nextInt(20) == 0 ? 200_000 : 50)));
				case 2 -> sb.append("ab").append(letters(random, 30))
						.append("Ab");
				default -> sb.append(letters(random, random.nextInt(30) == 0
						? 200_000 : 80));
			}
			sb.append('\n');
		}
		return sb.append(letters(random, 3)).toString();
	}

	private static String letters(Random random, int max) {
		char[] chars = new char[random.nextInt(max + 1)];
		for (int i = 0; i < chars.length; ++i) {
			chars[i] = "aab AB_\t".charAt(random.nextInt(8));
		}
		return new String(chars);
	}

	// From the start of each line on; a match is skipped over.
	private static List<Integer> naive(String s, Search.Query query) {
		String q = query.text();
		List<Integer> matches = new ArrayList<>();
		for (int at = 0, end; (end = at + q.length()) <= s.length(); ++at) {
			if (s.regionMatches(!query.matchCase(), at, q, 0, q.length()) &&
					(!query.wholeWord() || ((at == 0 || !word(s, at - 1)) &&
							(end == s.length() || !word(s, end))))) {
				matches.add(at);
				at = end - 1;
			}
		}
		return matches;
	}

	private static boolean word(String s, int at) {
		char c = s.charAt(at);
		return c == '_' || Character.isLetterOrDigit(c);
	}
}

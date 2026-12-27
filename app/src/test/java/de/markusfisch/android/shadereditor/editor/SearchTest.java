package de.markusfisch.android.shadereditor.editor;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

public class SearchTest {
	private static final Search.Cancel GO_ON = () -> false;
	private static final Text DISC = Text.of("float disc(vec2 p, float radius) {\n" +
			"\treturn smoothstep(radius + soft, Radius - soft, d);\n" +
			"}\n" +
			"float radiusB = _radius;");

	@Test
	public void anyCaseByDefaultAndExactCaseWhenAsked() {
		assertEquals(5, count("radius", false, false));
		assertEquals(4, count("radius", true, false));
		Search.Matches matches = Search.all(DISC, query("radius", true,
				false), GO_ON);
		assertEquals(DISC.toString().indexOf("radius"), matches.start(0));
		assertEquals(0, matches.indexOf(matches.start(0)));
		assertEquals(-1, matches.indexOf(matches.start(0) + 1));
		assertEquals(1, matches.after(matches.start(0) + 1));
		assertEquals(0, matches.after(0));
		assertEquals(4, matches.after(DISC.length()));
	}

	@Test
	public void aWholeWordHasNoLetterDigitOrUnderscoreBesideIt() {
		assertEquals(3, count("radius", false, true));
		assertEquals(0, count("adius", false, true));
		assertEquals(1, count("radiusB", true, true));
	}

	@Test
	public void matchesDoNotOverlap() {
		Search.Matches matches = Search.all(Text.of("aaaaa\naa"),
				query("aa", true, false), GO_ON);
		assertEquals(3, matches.count());
		assertEquals(0, matches.start(0));
		assertEquals(2, matches.start(1));
		assertEquals(6, matches.start(2));
	}

	@Test
	public void nextSkipsOverlappingMatchesAtTheCaret() {
		Text text = Text.of("aaaaa");
		Search.Query aa = query("aa", true, false);
		assertEquals(2, next(text, aa, 1));
		assertEquals(2, next(text, aa, 2));
		assertEquals(0, next(text, aa, 3));
	}

	@Test
	public void anEmptyQueryOrALineBreakMatchesNothing() {
		assertEquals(0, count("", false, false));
		assertEquals(0, count("radius)\n", false, false));
		assertEquals(-1, next(DISC, Search.Query.NONE, 0));
	}

	@Test
	public void nextAndPreviousGoRoundTheEnds() {
		Search.Query radius = query("radius", true, false);
		String s = DISC.toString();
		int first = s.indexOf("radius");
		int last = s.lastIndexOf("radius");
		assertEquals(first, next(DISC, radius, 0));
		assertEquals(first, next(DISC, radius, first));
		// From behind the last match, round to the first.
		assertEquals(first, next(DISC, radius, last + 6));
		assertEquals(last, previous(DISC, radius, first));
		assertEquals(first, previous(DISC, radius,
				s.indexOf("radius", first + 1)));
		// One match in one line is found from inside itself, around.
		Text one = Text.of("ab");
		Search.Query a = query("a", true, false);
		assertEquals(0, next(one, a, 1));
		assertEquals(0, previous(one, a, 0));
	}

	@Test
	public void nextAndPreviousStopAfterTheirCharacters() {
		Text text = Text.of("a\nb\nc\nradius");
		Search.Query radius = query("radius", true, false);
		assertEquals(Search.UNKNOWN, Search.next(text, radius, 0, 10,
				GO_ON));
		assertEquals(Search.UNKNOWN, Search.previous(text, radius, 0, 10,
				GO_ON));
		assertEquals(Search.UNKNOWN, Search.next(text, radius, 0,
				Integer.MAX_VALUE, () -> true));
		assertEquals(-1, next(text, query("x", true, false), 0));
	}

	@Test
	public void keepsAtMostMaxAndSaysThereAreMore() {
		StringBuilder sb = new StringBuilder();
		for (int i = 0; i < Search.MAX + 1; ++i) {
			sb.append("x\n");
		}
		Search.Matches matches = Search.all(Text.of(sb),
				query("x", true, false), GO_ON);
		assertEquals(Search.MAX, matches.count());
		assertTrue(matches.more());
		assertFalse(Search.all(DISC, query("x", true, false), GO_ON).more());
	}

	@Test
	public void replaceAllIsOneChangeAndOneUndo() {
		Document document = new Document(Text.of(
				"vec4 a = texture2D(t, uv);\nfloat b;\nvec4 c = TEXTURE2D(u);"));
		String before = document.text().toString();
		assertTrue(Search.replaceAll(document.text(),
				query("texture2D", false, true), "texture", 0, GO_ON)
				.in(document));
		assertEquals("vec4 a = texture(t, uv);\nfloat b;\nvec4 c = texture(u);",
				document.text().toString());
		document.undo();
		assertEquals(before, document.text().toString());
		assertFalse(document.canUndo());
		assertNull(Search.replaceAll(document.text(),
				query("zzz", true, false), "y", 0, GO_ON));
	}

	@Test
	public void replaceAllKeepsAPlaceInTheText() {
		Text text = Text.of("a col b\ncol = col;");
		// "a color b\ncolor = color;"
		int[][] places = {{0, 0}, {2, 2}, {3, 2}, {5, 7}, {8, 10}, {14, 18},
				{17, 23}};
		for (int[] place : places) {
			assertEquals(place[1], Search.replaceAll(text,
					query("col", true, false), "color", place[0],
					GO_ON).caret());
		}
	}

	@Test
	public void aMatchIsTheWholeRangeOnly() {
		Text text = Text.of("radius rad");
		Search.Query rad = query("RAD", false, true);
		assertTrue(Search.isMatch(text, rad, 7, 10));
		assertFalse(Search.isMatch(text, rad, 0, 3));
		assertFalse(Search.isMatch(text, rad, 7, 7));
		assertFalse(Search.isMatch(text, rad, 6, 9));
		assertFalse(Search.isMatch(text, Search.Query.NONE, 7, 7));
	}

	@Test
	public void replaceAllGoesOnBehindTheMatchesACountKeeps() {
		// In one long line, and in lines.
		for (String part : new String[]{"aaab", "aaa\nb"}) {
			String s = part.repeat(Search.MAX * 2);
			int caret = part.length() * Search.MAX;
			int[] looks = {0};
			Search.Replace all = Search.replaceAll(Text.of(s),
					query("aa", true, false), "xyz", caret, () -> {
						++looks[0];
						return false;
					});
			assertEquals(s.replace("aa", "xyz"), s.substring(0, all.from()) +
					all.text() + s.substring(all.to()));
			assertEquals(caret + Search.MAX, all.caret());
			// It can be cancelled whenever it looks.
			for (int look = looks[0]; look > 0; --look) {
				int[] left = {look};
				assertNull(Search.replaceAll(Text.of(s),
						query("aa", true, false), "xyz", caret,
						() -> --left[0] == 0));
			}
		}
	}

	// In any case, a letter can match one of another length in UTF-8.
	@Test
	public void replaceAllAtTheLimitCountsTheBytesOfWhatMatched() {
		Document document = full("i");
		int end = document.text().length();
		document.select(end, end);
		int[] refused = {0};
		document.addListener(new Document.Listener() {
			@Override
			public void onRefused(String reason) {
				++refused[0];
			}
		});
		Text before = document.text();
		assertFalse(Search.replaceAll(before, query("\u0130", false, false),
				"ab", end, GO_ON).in(document));
		assertSame(before, document.text());
		assertEquals(end, document.selection().start());
		assertEquals(1, refused[0]);

		document = full("a\u0130");
		assertTrue(Search.replaceAll(document.text(),
				query("ai", false, false), "xyz", 0, GO_ON).in(document));
		assertEquals("xyz", document.text().substring(0, 3));
	}

	@Test
	public void replaceAllStopsBuildingWhatIsRefusedAnyway() {
		Document document = new Document(Text.of("a".repeat(100_000)));
		Text before = document.text();
		Search.Replace all = Search.replaceAll(before,
				query("a", true, false), "x".repeat(100_000), 0, GO_ON);
		assertTrue(all.text().length() < Document.MAX_BYTES + 200_000);
		assertFalse(all.in(document));
		assertSame(before, document.text());

		// A text opened larger than the limit may still shrink.
		document = new Document(Text.of("ab".repeat(
				(int) Document.MAX_BYTES * 2 / 3)));
		assertTrue(Search.replaceAll(document.text(),
				query("a", true, false), "", 0, GO_ON).in(document));
		assertEquals(Document.MAX_BYTES * 2 / 3, document.text().length());
	}

	@Test
	public void aCancelledSearchHasNoResult() {
		assertNull(Search.all(DISC, query("radius", false, false),
				() -> true));
	}

	private static int next(Text text, Search.Query query, int offset) {
		return Search.next(text, query, offset, Integer.MAX_VALUE, GO_ON);
	}

	private static int previous(Text text, Search.Query query, int offset) {
		return Search.previous(text, query, offset, Integer.MAX_VALUE, GO_ON);
	}

	// Starts with match and has as many bytes as a text may have.
	private static Document full(String match) {
		return new Document(Text.of(match + "x".repeat((int)
				(Document.MAX_BYTES - Document.bytes(Text.of(match))))));
	}

	private static int count(String text, boolean matchCase,
			boolean wholeWord) {
		return Search.all(DISC, query(text, matchCase, wholeWord),
				GO_ON).count();
	}

	private static Search.Query query(String text, boolean matchCase,
			boolean wholeWord) {
		return new Search.Query(text, matchCase, wholeWord);
	}
}

package app.egpt.android.notes

import org.junit.Assert.assertEquals
import org.junit.Test

class MarkdownParseTest {
    private fun b(s: String) = MarkdownParse.blocks(s)
    private fun i(s: String) = MarkdownParse.inline(s)

    @Test fun headingLevels() {
        val r = b("# One\n### Three")
        assertEquals(Block.Heading(1, listOf(Span("One"))), r[0])
        assertEquals(Block.Heading(3, listOf(Span("Three"))), r[1])
    }

    @Test fun paragraphsJoinLinesAndSplitOnBlank() {
        val r = b("a\nb\n\nc")
        assertEquals(listOf(Block.Para(listOf(Span("a\nb"))), Block.Para(listOf(Span("c")))), r)
    }

    @Test fun bulletsAndNumbered() {
        val r = b("- x\n  - y\n1. one\n2) two")
        assertEquals(Block.Bullet(0, listOf(Span("x"))), r[0])
        assertEquals(Block.Bullet(1, listOf(Span("y"))), r[1])
        assertEquals(Block.Numbered(0, "1", listOf(Span("one"))), r[2])
        assertEquals(Block.Numbered(0, "2", listOf(Span("two"))), r[3])
    }

    @Test fun checkboxesCarrySourceLine() {
        val r = b("intro\n\n- [ ] todo\n- [x] done")
        assertEquals(Block.Check(0, false, 2, listOf(Span("todo"))), r[1])
        assertEquals(Block.Check(0, true, 3, listOf(Span("done"))), r[2])
    }

    @Test fun toggleFlipsOnlyThatLine() {
        val src = "- [ ] a\n- [x] b"
        assertEquals("- [x] a\n- [x] b", MarkdownParse.toggleCheck(src, 0))
        assertEquals("- [ ] a\n- [ ] b", MarkdownParse.toggleCheck(src, 1))
        assertEquals(src, MarkdownParse.toggleCheck(src, 5))
        assertEquals("  * [X] a".replace("X", " "), MarkdownParse.toggleCheck("  * [X] a", 0))
    }

    @Test fun fencedCodeKeepsMarkupLiteral() {
        val r = b("```\n# not heading\n- not list\n```\nafter")
        assertEquals(Block.Code("# not heading\n- not list"), r[0])
        assertEquals(Block.Para(listOf(Span("after"))), r[1])
    }

    @Test fun unclosedFenceRunsToEnd() = assertEquals(listOf<Block>(Block.Code("a\nb")), b("```\na\nb"))

    @Test fun rulesAndQuotes() {
        val r = b("---\n> q1\n> q2\n***")
        assertEquals(Block.Rule, r[0])
        assertEquals(Block.Quote(listOf(Span("q1"), Span("\n"), Span("q2"))), r[1])
        assertEquals(Block.Rule, r[2])
    }

    @Test fun boldItalicCode() {
        assertEquals(listOf(Span("a "), Span("b", bold = true), Span(" "), Span("c", italic = true), Span(" "), Span("d*e", code = true)), i("a **b** *c* `d*e`"))
    }

    @Test fun nestedEmphasis() =
        assertEquals(listOf(Span("a ", bold = true), Span("b", bold = true, italic = true)), i("**a _b_**"))

    @Test fun snakeCaseIsNotItalic() = assertEquals(listOf(Span("snake_case_name")), i("snake_case_name"))

    @Test fun unmatchedMarkersStayLiteral() = assertEquals(listOf(Span("2 * 3 and **open")), i("2 * 3 and **open"))

    @Test fun markdownLink() =
        assertEquals(listOf(Span("see "), Span("site", link = "https://ex.test/a"), Span(".")), i("see [site](https://ex.test/a)."))

    @Test fun bareUrlDropsTrailingPunctuation() =
        assertEquals(listOf(Span("go "), Span("https://ex.test/a", link = "https://ex.test/a"), Span(".")), i("go https://ex.test/a."))

    @Test fun backslashEscapes() = assertEquals(listOf(Span("*not*")), i("\\*not\\*"))

    @Test fun imageBecomesATappableLinkSpan() {
        assertEquals(listOf(Span("see "), Span("\uD83D\uDDBC cat", link = "/app/files/1")), i("see ![cat](/app/files/1)"))
        assertEquals(listOf(Span("\uD83D\uDDBC image", link = "u")), i("![](u)"))
    }

    @Test fun imageAloneOnItsLineIsABlock() {
        val r = b("before\n![pic](abc12345.files/a%20b.png)\nafter")
        assertEquals(Block.Para(listOf(Span("before"))), r[0])
        assertEquals(Block.Image("pic", "abc12345.files/a%20b.png"), r[1])
        assertEquals(Block.Para(listOf(Span("after"))), r[2])
    }

    @Test fun imageAmongTextStaysALink() {
        val r = b("see ![pic](http://x/y.png) here")
        assertEquals(listOf(Block.Para(i("see ![pic](http://x/y.png) here"))), r)
    }

    @Test fun noteImageUrlResolves() {
        val base = "https://node.example/"
        assertEquals("https://node.example/app/notes/diary-2026-01-02/files/a%20b.png", NoteImageUrl.resolve(base, "diary-2026-01-02.files/a%20b.png"))
        assertEquals("https://node.example/app/notes/abc12345/files/x.png", NoteImageUrl.resolve(base, "/app/notes/abc12345/files/x.png"))
        assertEquals("http://other/x.png", NoteImageUrl.resolve(base, "http://other/x.png"))
        assertEquals(null, NoteImageUrl.resolve(base, "random/x.png"))
    }
}

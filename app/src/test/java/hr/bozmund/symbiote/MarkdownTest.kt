package hr.bozmund.symbiote

import org.junit.Assert.assertEquals
import org.junit.Test

class MarkdownTest {
    @Test
    fun headingsParagraphsAndRules() {
        assertEquals(
            listOf(
                MdBlock.Heading(1, "Title"),
                MdBlock.Paragraph("Some text\nmore"),
                MdBlock.Rule,
                MdBlock.Heading(2, "Sub"),
            ),
            Markdown.parse("# Title\nSome text\nmore\n\n---\n## Sub"),
        )
    }

    @Test
    fun fencedCodeKeepsIndentationAndLanguage() {
        val b = Markdown.parse("before\n```kotlin\nfun a() {\n    b()\n}\n```\nafter")
        assertEquals(
            listOf(
                MdBlock.Paragraph("before"),
                MdBlock.Code("kotlin", "fun a() {\n    b()\n}"),
                MdBlock.Paragraph("after"),
            ),
            b,
        )
    }

    @Test
    fun unfinishedFenceShowsAsOpenCode() {
        assertEquals(listOf(MdBlock.Code("", "still streaming")), Markdown.parse("```\nstill streaming"))
    }

    @Test
    fun listsNestAndNumber() {
        val b = Markdown.parse("- one\n  - nested\n- two\n\n1. first\n2. second\n\nafter")
        assertEquals(
            MdBlock.Bullets(
                listOf(
                    MdItem("•", "one", 0),
                    MdItem("•", "nested", 1),
                    MdItem("•", "two", 0),
                    MdItem("1.", "first", 0),
                    MdItem("2.", "second", 0),
                ),
            ),
            b[0],
        )
        assertEquals(MdBlock.Paragraph("after"), b[1])
    }

    @Test
    fun quotesAndTables() {
        val b = Markdown.parse("> quoted\n> more\n\n| a | bb |\n|---|---|\n| 1 | **2** |")
        assertEquals(MdBlock.Quote("quoted\nmore"), b[0])
        val table = MdBlock.Table(listOf(listOf("a", "bb"), listOf("1", "**2**")))
        assertEquals(table, b[1])
        assertEquals(listOf("a  bb", "─  ──", "1  2"), Markdown.tableLines(table.rows))
    }

    @Test
    fun inlineStyles() {
        assertEquals(
            listOf(
                MdSpan("a "),
                MdSpan("bold", bold = true),
                MdSpan(" and "),
                MdSpan("it", italic = true),
                MdSpan(" "),
                MdSpan("code", code = true),
            ),
            Markdown.inline("a **bold** and *it* `code`"),
        )
    }

    @Test
    fun plainTextThatOnlyLooksLikeMarkup() {
        assertEquals(listOf(MdSpan("use snake_case_name here")), Markdown.inline("use snake_case_name here"))
        assertEquals(listOf(MdSpan("2 * 3 * 4")), Markdown.inline("2 * 3 * 4"))
        assertEquals(listOf(MdSpan("*not italic*")), Markdown.inline("\\*not italic\\*"))
        assertEquals(listOf(MdSpan("**unfinished")), Markdown.inline("**unfinished"))
    }

    @Test
    fun links() {
        assertEquals(
            listOf(MdSpan("see "), MdSpan("docs", url = "https://x.y/z"), MdSpan(" now")),
            Markdown.inline("see [docs](https://x.y/z) now"),
        )
    }
}

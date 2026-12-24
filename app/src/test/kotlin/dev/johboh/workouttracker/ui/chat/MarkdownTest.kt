package dev.johboh.workouttracker.ui.chat

import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import dev.johboh.workouttracker.ui.chat.Markdown.Block
import dev.johboh.workouttracker.ui.chat.Markdown.Item
import org.junit.Assert.assertEquals
import org.junit.Test

class MarkdownTest {
    @Test fun `headings, paragraphs and lists`() {
        val md = """
            ## This week
            You trained **3 times**.
            Good work.

            - Bench Press: 80 kg
              (up from 75)
            - Rows
              1. first
            3. Next
        """.trimIndent()
        assertEquals(
            listOf(
                Block.Heading(2, "This week"),
                Block.Paragraph("You trained **3 times**.\nGood work."),
                Block.Items(
                    listOf(
                        Item("•", 0, "Bench Press: 80 kg (up from 75)"),
                        Item("•", 0, "Rows"),
                        Item("1.", 1, "first"),
                        Item("3.", 0, "Next"),
                    ),
                ),
            ),
            Markdown.blocks(md),
        )
    }

    @Test fun `a table, a rule, code and a quote`() {
        val md = """
            | Exercise | Best |
            |---|:---:|
            | RDL | 80 kg |
            | Row | 31 kg | extra |
            | Plank |

            ---
            ```
            x = 1
            ```
            > Keep going
        """.trimIndent()
        assertEquals(
            listOf(
                Block.Table(listOf("Exercise", "Best"), listOf(listOf("RDL", "80 kg"), listOf("Row", "31 kg"), listOf("Plank", ""))),
                Block.Rule,
                Block.Code("x = 1"),
                Block.Quote("Keep going"),
            ),
            Markdown.blocks(md),
        )
    }

    @Test fun `an unfinished code block or table header shows what has arrived`() {
        assertEquals(listOf(Block.Code("x = 1")), Markdown.blocks("```\nx = 1"))
        assertEquals(listOf(Block.Paragraph("| A | B |")), Markdown.blocks("| A | B |"))
    }

    private val styles = Markdown.InlineStyles(SpanStyle(), SpanStyle())

    @Test fun `inline bold, italic, code and links lose their markers`() {
        val s = Markdown.inline("**80 kg** for *3 × 8*, `RDL` and [the page](https://example.org) snake_case_name", styles)
        assertEquals("80 kg for 3 × 8, RDL and the page snake_case_name", s.text)
        val bold = s.spanStyles.single { it.item.fontWeight == FontWeight.Bold }
        assertEquals("80 kg", s.text.substring(bold.start, bold.end))
        val italic = s.spanStyles.single { it.item.fontStyle == FontStyle.Italic }
        assertEquals("3 × 8", s.text.substring(italic.start, italic.end))
        assertEquals(1, s.getLinkAnnotations(0, s.length).size)
    }

    @Test fun `unclosed markers stay as typed while the answer streams in`() {
        assertEquals("You did **80", Markdown.inline("You did **80", styles).text)
        assertEquals("2 * 3 = 6", Markdown.inline("2 * 3 = 6", styles).text)
    }
}

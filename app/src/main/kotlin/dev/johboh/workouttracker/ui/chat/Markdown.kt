package dev.johboh.workouttracker.ui.chat

import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.LinkAnnotation
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextLinkStyles
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.withLink
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp

/**
 * The Markdown the chat answers in: headings, paragraphs, bullet and numbered lists, small tables,
 * code, quotes and rules; inline bold, italic, strikethrough, code and links. Answers arrive in
 * pieces, so anything unfinished (an unclosed `**`) simply shows as typed until it is closed.
 */
object Markdown {
    sealed interface Block {
        data class Heading(val level: Int, val text: String) : Block
        data class Paragraph(val text: String) : Block
        data class Items(val items: List<Item>) : Block
        data class Table(val header: List<String>, val rows: List<List<String>>) : Block
        data class Code(val text: String) : Block
        data class Quote(val text: String) : Block
        data object Rule : Block
    }

    /** A list item; [marker] is "•" or the number with its dot, [depth] 0 for the outer list. */
    data class Item(val marker: String, val depth: Int, val text: String)

    private val HEADING = Regex("""^(#{1,6})\s+(.*?)\s*#*\s*$""")
    private val ITEM = Regex("""^(\s*)([-*+]|\d{1,3}[.)])\s+(.*)$""")
    private val RULE = Regex("""^\s*([-*_])(\s*\1){2,}\s*$""")
    private val TABLE_SEPARATOR = Regex("""^\s*\|?\s*:?-{1,}:?\s*(\|\s*:?-{1,}:?\s*)*\|?\s*$""")

    fun blocks(markdown: String): List<Block> {
        val lines = markdown.replace("\r\n", "\n").split('\n')
        val out = mutableListOf<Block>()
        val paragraph = mutableListOf<String>()
        val items = mutableListOf<Item>()

        fun flushParagraph() {
            if (paragraph.isNotEmpty()) out += Block.Paragraph(paragraph.joinToString("\n"))
            paragraph.clear()
        }
        fun flushItems() {
            if (items.isNotEmpty()) out += Block.Items(items.toList())
            items.clear()
        }
        fun flush() { flushParagraph(); flushItems() }

        var i = 0
        while (i < lines.size) {
            val line = lines[i]
            val trimmed = line.trim()
            when {
                trimmed.startsWith("```") -> {
                    flush()
                    val code = mutableListOf<String>()
                    i++
                    while (i < lines.size && !lines[i].trim().startsWith("```")) code += lines[i++]
                    out += Block.Code(code.joinToString("\n"))
                }
                trimmed.isEmpty() -> flush()
                HEADING.matches(trimmed) -> {
                    flush()
                    val m = HEADING.matchEntire(trimmed)!!
                    out += Block.Heading(m.groupValues[1].length, m.groupValues[2])
                }
                RULE.matches(line) && paragraph.isEmpty() -> {
                    flush()
                    out += Block.Rule
                }
                trimmed.contains('|') && i + 1 < lines.size && TABLE_SEPARATOR.matches(lines[i + 1]) &&
                    lines[i + 1].contains('-') -> {
                    flush()
                    val header = cells(trimmed)
                    i += 2
                    val rows = mutableListOf<List<String>>()
                    while (i < lines.size && lines[i].trim().let { it.isNotEmpty() && it.contains('|') }) {
                        rows += cells(lines[i].trim()).let { r -> List(header.size) { k -> r.getOrElse(k) { "" } } }
                        i++
                    }
                    out += Block.Table(header, rows)
                    continue
                }
                ITEM.matches(line) -> {
                    flushParagraph()
                    val m = ITEM.matchEntire(line)!!
                    val marker = m.groupValues[2].let { if (it[0].isDigit()) it.dropLast(1) + "." else "•" }
                    items += Item(marker, depth = m.groupValues[1].replace("\t", "    ").length / 2, text = m.groupValues[3])
                }
                items.isNotEmpty() && line.startsWith(" ") -> {
                    // A continuation line of the last item.
                    val last = items.removeAt(items.lastIndex)
                    items += last.copy(text = last.text + " " + trimmed)
                }
                trimmed.startsWith(">") -> {
                    flush()
                    val quote = mutableListOf<String>()
                    while (i < lines.size && lines[i].trim().startsWith(">")) {
                        quote += lines[i].trim().removePrefix(">").trim()
                        i++
                    }
                    out += Block.Quote(quote.joinToString("\n"))
                    continue
                }
                else -> {
                    flushItems()
                    paragraph += trimmed
                }
            }
            i++
        }
        flush()
        return out
    }

    private fun cells(row: String): List<String> =
        row.trim().removePrefix("|").removeSuffix("|").split('|').map { it.trim() }

    data class InlineStyles(val code: SpanStyle, val link: SpanStyle)

    /** Inline Markdown as styled text. */
    fun inline(text: String, styles: InlineStyles): AnnotatedString = buildAnnotatedString { appendInline(text, styles) }

    private fun AnnotatedString.Builder.appendInline(text: String, styles: InlineStyles) {
        var i = 0
        val plain = StringBuilder()
        fun flushPlain() {
            if (plain.isNotEmpty()) append(plain.toString())
            plain.clear()
        }
        while (i < text.length) {
            val c = text[i]
            // Strong, strikethrough: a doubled marker with a closing one further on.
            val double = text.startsWith("**", i) || text.startsWith("__", i) || text.startsWith("~~", i)
            if (double) {
                val marker = text.substring(i, i + 2)
                val end = text.indexOf(marker, i + 2)
                if (end > i + 2) {
                    flushPlain()
                    val style = if (marker == "~~") SpanStyle(textDecoration = TextDecoration.LineThrough) else SpanStyle(fontWeight = FontWeight.Bold)
                    withStyle(style) { appendInline(text.substring(i + 2, end), styles) }
                    i = end + 2
                    continue
                }
            }
            when {
                c == '`' -> {
                    val end = text.indexOf('`', i + 1)
                    if (end > i) {
                        flushPlain()
                        withStyle(styles.code) { append(text.substring(i + 1, end)) }
                        i = end + 1
                        continue
                    }
                }
                (c == '*' || c == '_') && i + 1 < text.length && !text[i + 1].isWhitespace() &&
                    (c == '*' || i == 0 || !text[i - 1].isLetterOrDigit()) -> {
                    val end = closingEmphasis(text, i + 1, c)
                    if (end > i + 1) {
                        flushPlain()
                        withStyle(SpanStyle(fontStyle = FontStyle.Italic)) { appendInline(text.substring(i + 1, end), styles) }
                        i = end + 1
                        continue
                    }
                }
                c == '[' -> {
                    val close = text.indexOf("](", i + 1)
                    val end = if (close > i) text.indexOf(')', close + 2) else -1
                    if (close > i && end > close) {
                        flushPlain()
                        val url = text.substring(close + 2, end).trim()
                        withLink(LinkAnnotation.Url(url, TextLinkStyles(styles.link))) { appendInline(text.substring(i + 1, close), styles) }
                        i = end + 1
                        continue
                    }
                }
            }
            plain.append(c)
            i++
        }
        flushPlain()
    }

    /** The closing single `*` or `_` (not part of a double one), or -1. */
    private fun closingEmphasis(text: String, from: Int, marker: Char): Int {
        var j = from
        while (j < text.length) {
            if (text[j] == marker && !text[j - 1].isWhitespace()) {
                val doubled = j + 1 < text.length && text[j + 1] == marker
                val wordAfter = marker == '_' && j + 1 < text.length && text[j + 1].isLetterOrDigit()
                if (!doubled && !wordAfter) return j
                if (doubled) j++
            }
            j++
        }
        return -1
    }
}

/** Renders [markdown] in the app's type scale. */
@Composable
fun MarkdownText(markdown: String, modifier: Modifier = Modifier, color: Color = MaterialTheme.colorScheme.onSurface) {
    val blocks = remember(markdown) { Markdown.blocks(markdown) }
    val scheme = MaterialTheme.colorScheme
    val styles = Markdown.InlineStyles(
        code = SpanStyle(fontFamily = FontFamily.Monospace, background = scheme.surfaceVariant),
        link = SpanStyle(color = scheme.primary, textDecoration = TextDecoration.Underline),
    )
    val body = MaterialTheme.typography.bodyLarge.copy(color = color)
    Column(modifier, verticalArrangement = Arrangement.spacedBy(8.dp)) {
        blocks.forEach { block ->
            when (block) {
                is Markdown.Block.Heading -> Text(
                    Markdown.inline(block.text, styles),
                    style = when (block.level) {
                        1 -> MaterialTheme.typography.titleLarge
                        2 -> MaterialTheme.typography.titleMedium
                        else -> MaterialTheme.typography.titleSmall
                    },
                    color = color,
                    modifier = Modifier.padding(top = 4.dp),
                )
                is Markdown.Block.Paragraph -> Text(Markdown.inline(block.text, styles), style = body)
                is Markdown.Block.Items -> Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    block.items.forEach { item ->
                        Row(Modifier.padding(start = (item.depth * 16).dp)) {
                            Text(item.marker, style = body, modifier = Modifier.width(if (item.marker == "•") 18.dp else 26.dp))
                            Text(Markdown.inline(item.text, styles), style = body)
                        }
                    }
                }
                is Markdown.Block.Table -> MarkdownTable(block, styles)
                is Markdown.Block.Code -> Text(
                    block.text,
                    style = MaterialTheme.typography.bodyMedium.copy(fontFamily = FontFamily.Monospace),
                    color = color,
                    softWrap = false,
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(scheme.surfaceVariant, RoundedCornerShape(8.dp))
                        .horizontalScroll(rememberScrollState())
                        .padding(12.dp),
                )
                is Markdown.Block.Quote -> Row(Modifier.height(IntrinsicSize.Min)) {
                    Box(Modifier.width(3.dp).fillMaxHeight().background(scheme.outlineVariant))
                    Text(
                        Markdown.inline(block.text, styles),
                        style = body.copy(color = scheme.onSurfaceVariant),
                        modifier = Modifier.padding(start = 12.dp),
                    )
                }
                Markdown.Block.Rule -> HorizontalDivider(Modifier.padding(vertical = 4.dp))
            }
        }
    }
}

/**
 * Column by column, one line per cell, so the rows line up; wide tables scroll sideways.
 */
@Composable
private fun MarkdownTable(table: Markdown.Block.Table, styles: Markdown.InlineStyles) {
    val scheme = MaterialTheme.colorScheme
    val style = MaterialTheme.typography.bodyMedium
    Row(
        Modifier
            .horizontalScroll(rememberScrollState())
            .background(scheme.surfaceContainerLow, RoundedCornerShape(8.dp)),
    ) {
        table.header.indices.forEach { col ->
            Column {
                Text(
                    Markdown.inline(table.header[col], styles),
                    style = style.copy(fontWeight = FontWeight.Bold),
                    maxLines = 1,
                    softWrap = false,
                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                )
                table.rows.forEach { row ->
                    Text(
                        Markdown.inline(row[col], styles),
                        style = style,
                        maxLines = 1,
                        softWrap = false,
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                    )
                }
            }
        }
    }
}

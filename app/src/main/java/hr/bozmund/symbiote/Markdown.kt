package hr.bozmund.symbiote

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
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.ContentCopy
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.LinkAnnotation
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.withLink
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp

/** One block of a chat message's Markdown. */
sealed interface MdBlock {
    data class Heading(val level: Int, val text: String) : MdBlock
    data class Paragraph(val text: String) : MdBlock
    data class Code(val lang: String, val code: String) : MdBlock
    data class Bullets(val items: List<MdItem>) : MdBlock
    data class Quote(val text: String) : MdBlock
    data class Table(val rows: List<List<String>>) : MdBlock
    data object Rule : MdBlock
}

/** A list item: its marker ("•" or "3."), inline text and nesting depth. */
data class MdItem(val marker: String, val text: String, val depth: Int)

/** A run of inline text with one style. */
data class MdSpan(
    val text: String,
    val bold: Boolean = false,
    val italic: Boolean = false,
    val code: Boolean = false,
    val url: String? = null,
)

/**
 * A small Markdown reader for chat messages: headings, paragraphs, fenced
 * code, bullet and numbered lists, quotes, tables, rules, and inline bold,
 * italic, code and links. It is deliberately forgiving: an unfinished fence
 * or emphasis (a message still arriving) shows as plain text or open code
 * rather than failing. Built in because the maintained Compose Markdown
 * library needs a newer Compose and Kotlin than this app uses.
 */
object Markdown {
    private val FENCE = Regex("^(`{3,}|~{3,})\\s*([^`\\s]*).*$")
    private val HEADING = Regex("^(#{1,6})\\s+(.*?)\\s*#*\\s*$")
    private val RULE = Regex("^([-*_])(?:\\s*\\1){2,}\\s*$")
    private val BULLET = Regex("^(\\s*)[-*+]\\s+(.*)$")
    private val NUMBER = Regex("^(\\s*)(\\d{1,9})[.)]\\s+(.*)$")
    private val TABLE_SEP = Regex("^\\|?\\s*:?-{2,}:?\\s*(\\|\\s*:?-{2,}:?\\s*)*\\|?\\s*$")
    private const val ESCAPABLE = "\\`*_{}[]()#+-.!|>~"

    fun parse(src: String): List<MdBlock> {
        val lines = src.replace("\r\n", "\n").replace('\r', '\n').split('\n')
        val out = ArrayList<MdBlock>()
        val para = ArrayList<String>()
        fun flush() {
            if (para.isNotEmpty()) {
                out += MdBlock.Paragraph(para.joinToString("\n"))
                para.clear()
            }
        }
        var i = 0
        while (i < lines.size) {
            val line = lines[i]
            val t = line.trim()
            val fence = FENCE.matchEntire(t)
            if (fence != null) {
                flush()
                val mark = fence.groupValues[1]
                val indent = indentOf(line)
                val body = ArrayList<String>()
                i++
                while (i < lines.size) {
                    val close = lines[i].trim()
                    if (close.length >= mark.length && close.all { it == mark[0] }) break
                    body += lines[i].drop(minOf(indent, indentOf(lines[i])))
                    i++
                }
                out += MdBlock.Code(fence.groupValues[2], body.joinToString("\n"))
                i++ // the closing fence (or past the end of an unfinished one)
                continue
            }
            if (t.isEmpty()) {
                flush()
                i++
                continue
            }
            val heading = HEADING.matchEntire(t)
            if (heading != null) {
                flush()
                out += MdBlock.Heading(heading.groupValues[1].length, heading.groupValues[2])
                i++
                continue
            }
            if (RULE.matches(t)) {
                flush()
                out += MdBlock.Rule
                i++
                continue
            }
            if (t.startsWith("|") && i + 1 < lines.size && TABLE_SEP.matches(lines[i + 1].trim())) {
                flush()
                val rows = ArrayList<List<String>>()
                rows += cells(t)
                i += 2
                while (i < lines.size && lines[i].trim().startsWith("|")) {
                    rows += cells(lines[i].trim())
                    i++
                }
                out += MdBlock.Table(rows)
                continue
            }
            if (t.startsWith(">")) {
                flush()
                val quote = ArrayList<String>()
                while (i < lines.size && lines[i].trim().startsWith(">")) {
                    quote += lines[i].trim().removePrefix(">").removePrefix(" ")
                    i++
                }
                out += MdBlock.Quote(quote.joinToString("\n").trim())
                continue
            }
            if (isItem(line)) {
                flush()
                val base = indentOf(line)
                val items = ArrayList<MdItem>()
                while (i < lines.size) {
                    val l = lines[i]
                    val b = BULLET.matchEntire(l)
                    val n = if (b == null) NUMBER.matchEntire(l) else null
                    when {
                        b != null -> items += MdItem("•", b.groupValues[2], depth(b.groupValues[1], base))
                        n != null -> items += MdItem(n.groupValues[2] + ".", n.groupValues[3], depth(n.groupValues[1], base))
                        l.isBlank() -> {
                            // A blank line ends the list unless another item follows.
                            var j = i + 1
                            while (j < lines.size && lines[j].isBlank()) j++
                            if (j < lines.size && isItem(lines[j])) {
                                i = j
                                continue
                            }
                            break
                        }
                        indentOf(l) > base && items.isNotEmpty() && FENCE.matchEntire(l.trim()) == null -> {
                            val last = items.removeAt(items.lastIndex)
                            items += last.copy(text = last.text + "\n" + l.trim())
                        }
                        else -> break
                    }
                    i++
                }
                out += MdBlock.Bullets(items)
                continue
            }
            para += t
            i++
        }
        flush()
        return out
    }

    fun inline(src: String): List<MdSpan> {
        val out = ArrayList<MdSpan>()
        inlineInto(src, bold = false, italic = false, out = out)
        return out
    }

    /** Table rows as aligned monospace lines; inline markers are dropped. */
    fun tableLines(rows: List<List<String>>): List<String> {
        if (rows.isEmpty()) return emptyList()
        val plain = rows.map { r -> r.map { cell -> inline(cell).joinToString("") { it.text } } }
        val cols = plain.maxOf { it.size }
        val widths = IntArray(cols) { c -> plain.maxOf { it.getOrNull(c)?.length ?: 0 } }
        val lines = ArrayList<String>()
        plain.forEachIndexed { r, row ->
            lines += (0 until cols).joinToString("  ") { c -> (row.getOrNull(c) ?: "").padEnd(widths[c]) }.trimEnd()
            if (r == 0) lines += widths.joinToString("  ") { "─".repeat(it) }
        }
        return lines
    }

    private fun inlineInto(s: String, bold: Boolean, italic: Boolean, out: MutableList<MdSpan>) {
        val buf = StringBuilder()
        fun flush() {
            if (buf.isNotEmpty()) {
                out += MdSpan(buf.toString(), bold, italic)
                buf.setLength(0)
            }
        }
        var i = 0
        while (i < s.length) {
            val c = s[i]
            if (c == '\\' && i + 1 < s.length && s[i + 1] in ESCAPABLE) {
                buf.append(s[i + 1])
                i += 2
                continue
            }
            if (c == '`') {
                var ticks = 1
                while (i + ticks < s.length && s[i + ticks] == '`') ticks++
                val fence = "`".repeat(ticks)
                val end = s.indexOf(fence, i + ticks)
                if (end > i + ticks - 1 && end >= 0) {
                    flush()
                    out += MdSpan(s.substring(i + ticks, end), bold, italic, code = true)
                    i = end + ticks
                    continue
                }
                buf.append(fence)
                i += ticks
                continue
            }
            if ((c == '*' || c == '_') && i + 1 < s.length && s[i + 1] == c) {
                val mark = "$c$c"
                val end = closing(s, i + 2, mark)
                if (end > i + 2 && canOpen(s, i, 2, c)) {
                    flush()
                    inlineInto(s.substring(i + 2, end), true, italic, out)
                    i = end + 2
                    continue
                }
                buf.append(mark)
                i += 2
                continue
            }
            if (c == '*' || c == '_') {
                val end = closing(s, i + 1, c.toString())
                if (end > i + 1 && canOpen(s, i, 1, c)) {
                    flush()
                    inlineInto(s.substring(i + 1, end), bold, true, out)
                    i = end + 1
                    continue
                }
                buf.append(c)
                i++
                continue
            }
            if (c == '[') {
                val mid = s.indexOf("](", i + 1)
                val end = if (mid > i) s.indexOf(')', mid + 2) else -1
                if (mid > i && end > mid && '\n' !in s.substring(i, end)) {
                    flush()
                    val url = s.substring(mid + 2, end).trim()
                    out += MdSpan(s.substring(i + 1, mid), bold, italic, url = url)
                    i = end + 1
                    continue
                }
            }
            buf.append(c)
            i++
        }
        flush()
    }

    /** An opening delimiter needs text after it; `_` never opens inside a word (snake_case). */
    private fun canOpen(s: String, i: Int, n: Int, c: Char): Boolean {
        val next = s.getOrNull(i + n) ?: return false
        if (next.isWhitespace()) return false
        if (c == '_' && i > 0 && s[i - 1].isLetterOrDigit()) return false
        return true
    }

    /** Index of the delimiter closing [mark] at or after [from], or -1. */
    private fun closing(s: String, from: Int, mark: String): Int {
        var j = s.indexOf(mark, from)
        while (j >= 0) {
            val after = s.getOrNull(j + mark.length)
            val prevOk = j > 0 && !s[j - 1].isWhitespace()
            val wordOk = mark[0] != '_' || after == null || !after.isLetterOrDigit()
            // A single `*` must not be half of a `**`.
            val single = mark.length == 2 || (after != mark[0] && s[j - 1] != mark[0])
            if (prevOk && wordOk && single) return j
            j = s.indexOf(mark, j + 1)
        }
        return -1
    }

    private fun cells(row: String): List<String> =
        row.trim().removePrefix("|").removeSuffix("|").split('|').map { it.trim() }

    private fun isItem(line: String) = BULLET.matches(line) || NUMBER.matches(line)

    private fun indentOf(line: String): Int {
        var n = 0
        for (ch in line) {
            n += when (ch) {
                ' ' -> 1
                '\t' -> 4
                else -> return n
            }
        }
        return n
    }

    private fun depth(indent: String, base: Int): Int =
        ((indentOf(indent) - base).coerceAtLeast(0) / 2).coerceAtMost(4)

    fun annotate(spans: List<MdSpan>, codeBackground: Color, linkColor: Color): AnnotatedString =
        buildAnnotatedString {
            for (sp in spans) {
                val style = SpanStyle(
                    fontWeight = if (sp.bold) FontWeight.SemiBold else null,
                    fontStyle = if (sp.italic) FontStyle.Italic else null,
                    fontFamily = if (sp.code) FontFamily.Monospace else null,
                    background = if (sp.code) codeBackground else Color.Unspecified,
                    color = if (sp.url != null) linkColor else Color.Unspecified,
                    textDecoration = if (sp.url != null) TextDecoration.Underline else null,
                )
                val url = sp.url
                if (url != null && (url.startsWith("https://") || url.startsWith("http://"))) {
                    withLink(LinkAnnotation.Url(url)) { withStyle(style) { append(sp.text) } }
                } else {
                    withStyle(style) { append(sp.text) }
                }
            }
        }
}

/** Renders a chat message's Markdown like a chat app: plain flowing text, no card. */
@Composable
fun MarkdownText(text: String, modifier: Modifier = Modifier) {
    val blocks = remember(text) { Markdown.parse(text) }
    Column(modifier, verticalArrangement = Arrangement.spacedBy(8.dp)) {
        for (b in blocks) MdBlockView(b)
    }
}

@Composable
private fun rememberInline(text: String): AnnotatedString {
    val codeBg = MaterialTheme.colorScheme.surfaceVariant
    val link = MaterialTheme.colorScheme.primary
    return remember(text, codeBg, link) { Markdown.annotate(Markdown.inline(text), codeBg, link) }
}

@Composable
private fun MdBlockView(b: MdBlock) {
    val body = MaterialTheme.typography.bodyLarge
    when (b) {
        is MdBlock.Heading -> Text(
            rememberInline(b.text),
            style = when (b.level) {
                1 -> MaterialTheme.typography.titleLarge
                2 -> MaterialTheme.typography.titleMedium
                else -> MaterialTheme.typography.titleSmall
            },
            fontWeight = FontWeight.SemiBold,
            modifier = Modifier.padding(top = 4.dp),
        )
        is MdBlock.Paragraph -> Text(rememberInline(b.text), style = body)
        is MdBlock.Code -> CodeBlock(b)
        is MdBlock.Bullets -> Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
            for (item in b.items) {
                Row(Modifier.padding(start = (item.depth * 16).dp)) {
                    Text(
                        item.marker,
                        style = body,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.widthIn(min = 18.dp).padding(end = 6.dp),
                    )
                    Text(rememberInline(item.text), style = body, modifier = Modifier.weight(1f))
                }
            }
        }
        is MdBlock.Quote -> Row(Modifier.height(IntrinsicSize.Min)) {
            Box(
                Modifier.width(3.dp).fillMaxHeight()
                    .background(MaterialTheme.colorScheme.primary.copy(alpha = 0.5f), RoundedCornerShape(2.dp)),
            )
            Text(
                rememberInline(b.text),
                style = body,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(start = 10.dp),
            )
        }
        is MdBlock.Table -> TableBlock(b)
        MdBlock.Rule -> HorizontalDivider(Modifier.padding(vertical = 4.dp))
    }
}

@Composable
private fun CodeBlock(b: MdBlock.Code) {
    val clipboard = LocalClipboardManager.current
    Surface(shape = RoundedCornerShape(10.dp), color = Color(0xFF0B0F14), modifier = Modifier.fillMaxWidth()) {
        Column {
            Row(
                Modifier.fillMaxWidth().background(Color(0xFF151B23)).padding(start = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    b.lang.ifBlank { "code" },
                    style = MaterialTheme.typography.labelMedium,
                    color = Color(0xFF9AA7B4),
                    modifier = Modifier.weight(1f),
                )
                IconButton(onClick = { clipboard.setText(AnnotatedString(b.code)) }, modifier = Modifier.size(36.dp)) {
                    Icon(Icons.Outlined.ContentCopy, contentDescription = "Copy code", modifier = Modifier.size(16.dp), tint = Color(0xFF9AA7B4))
                }
            }
            Text(
                b.code,
                fontFamily = FontFamily.Monospace,
                style = MaterialTheme.typography.bodySmall,
                color = Color(0xFFE1E5EC),
                softWrap = false,
                modifier = Modifier.horizontalScroll(rememberScrollState()).padding(12.dp),
            )
        }
    }
}

@Composable
private fun TableBlock(b: MdBlock.Table) {
    val text = remember(b) {
        val lines = Markdown.tableLines(b.rows)
        buildAnnotatedString {
            lines.forEachIndexed { i, l ->
                if (i > 0) append('\n')
                if (i == 0) withStyle(SpanStyle(fontWeight = FontWeight.SemiBold)) { append(l) } else append(l)
            }
        }
    }
    Surface(shape = RoundedCornerShape(10.dp), color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.6f)) {
        Text(
            text,
            fontFamily = FontFamily.Monospace,
            style = MaterialTheme.typography.bodySmall,
            softWrap = false,
            modifier = Modifier.horizontalScroll(rememberScrollState()).padding(10.dp),
        )
    }
}

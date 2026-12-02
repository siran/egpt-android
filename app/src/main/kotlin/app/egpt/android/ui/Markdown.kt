package app.egpt.android.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.LocalContentColor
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

private sealed interface Block {
    data class Para(val text: String) : Block
    data class Item(val marker: String, val text: String) : Block
    data class Code(val text: String) : Block
}

private val bulletRe = Regex("""^\s*[-*+]\s+(.*)""")
private val numberRe = Regex("""^\s*(\d+)[.)]\s+(.*)""")
private val headingRe = Regex("""^\s*#{1,6}\s+(.*)""")
private val linkRe = Regex("""\[([^\]]+)]\(([^)\s]+)\)""")
private val urlRe = Regex("""https?://[^\s<>]+""")

private fun blocks(src: String): List<Block> {
    val out = mutableListOf<Block>()
    val para = StringBuilder()
    fun flush() { if (para.isNotEmpty()) { out += Block.Para(para.toString().trim()); para.clear() } }
    val lines = src.replace("\r\n", "\n").split('\n')
    var i = 0
    while (i < lines.size) {
        val l = lines[i]
        if (l.trimStart().startsWith("```")) {
            flush()
            val code = StringBuilder()
            i++
            while (i < lines.size && !lines[i].trimStart().startsWith("```")) { code.appendLine(lines[i]); i++ }
            out += Block.Code(code.toString().trimEnd('\n'))
        } else if (l.isBlank()) {
            flush()
        } else {
            val b = bulletRe.find(l)
            val n = numberRe.find(l)
            val h = headingRe.find(l)
            when {
                b != null -> { flush(); out += Block.Item("•", b.groupValues[1]) }
                n != null -> { flush(); out += Block.Item(n.groupValues[1] + ".", n.groupValues[2]) }
                h != null -> { flush(); out += Block.Para("**" + h.groupValues[1] + "**") }
                else -> { if (para.isNotEmpty()) para.append('\n'); para.append(l.trim()) }
            }
        }
        i++
    }
    flush()
    return out
}

private fun AnnotatedString.Builder.inline(s: String, linkColor: Color, codeBg: Color) {
    val plain = StringBuilder()
    fun flush() { if (plain.isNotEmpty()) { append(plain.toString()); plain.clear() } }
    fun link(url: String, label: String) {
        flush()
        withLink(LinkAnnotation.Url(url, TextLinkStyles(SpanStyle(color = linkColor, textDecoration = TextDecoration.Underline)))) { append(label) }
    }
    var i = 0
    while (i < s.length) {
        val c = s[i]
        var done = false
        if (c == '`') {
            val e = s.indexOf('`', i + 1)
            if (e > i + 1) {
                flush()
                withStyle(SpanStyle(fontFamily = FontFamily.Monospace, background = codeBg)) { append(s.substring(i + 1, e)) }
                i = e + 1; done = true
            }
        } else if (s.startsWith("**", i)) {
            val e = s.indexOf("**", i + 2)
            if (e > i + 2) {
                flush()
                withStyle(SpanStyle(fontWeight = FontWeight.Bold)) { inline(s.substring(i + 2, e), linkColor, codeBg) }
                i = e + 2; done = true
            }
        } else if (c == '*' && i + 1 < s.length && !s[i + 1].isWhitespace()) {
            val e = s.indexOf('*', i + 1)
            if (e > i + 1 && !s[e - 1].isWhitespace()) {
                flush()
                withStyle(SpanStyle(fontStyle = FontStyle.Italic)) { inline(s.substring(i + 1, e), linkColor, codeBg) }
                i = e + 1; done = true
            }
        } else if (c == '[') {
            val m = linkRe.find(s, i)?.takeIf { it.range.first == i }
            if (m != null) { link(m.groupValues[2], m.groupValues[1]); i = m.range.last + 1; done = true }
        } else if (c == 'h') {
            val m = urlRe.find(s, i)?.takeIf { it.range.first == i }
            if (m != null) {
                val url = m.value.trimEnd('.', ',', ';', ':', ')', '!', '?')
                link(url, url); i += url.length; done = true
            }
        }
        if (!done) { plain.append(c); i++ }
    }
    flush()
}

@Composable
fun Markdown(text: String, modifier: Modifier = Modifier) {
    val linkColor = MaterialTheme.colorScheme.primary
    val codeBg = LocalContentColor.current.copy(alpha = 0.12f)
    val parsed = remember(text) { blocks(text) }
    Column(modifier, verticalArrangement = Arrangement.spacedBy(6.dp)) {
        parsed.forEach { b ->
            when (b) {
                is Block.Para -> Text(buildAnnotatedString { inline(b.text, linkColor, codeBg) })
                is Block.Item -> Row {
                    Text(b.marker, modifier = Modifier.padding(end = 6.dp))
                    Text(buildAnnotatedString { inline(b.text, linkColor, codeBg) }, modifier = Modifier.weight(1f))
                }
                is Block.Code -> Text(
                    b.text,
                    fontFamily = FontFamily.Monospace,
                    style = MaterialTheme.typography.bodySmall,
                    modifier = Modifier.fillMaxWidth().background(codeBg, RoundedCornerShape(6.dp)).padding(8.dp)
                )
            }
        }
    }
}

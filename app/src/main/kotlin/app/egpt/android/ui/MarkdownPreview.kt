package app.egpt.android.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Checkbox
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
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
import app.egpt.android.notes.Block
import app.egpt.android.notes.GalleryLogic
import app.egpt.android.notes.MarkdownParse
import app.egpt.android.net.NodeApi
import app.egpt.android.notes.Span

@Composable
fun MarkdownPreview(source: String, onToggle: (Int) -> Unit, modifier: Modifier = Modifier, api: NodeApi? = null) {
    val blocks = MarkdownParse.blocks(source)
    val gallery = GalleryLogic.fromBlocks(blocks)
    var galleryAt by remember { mutableStateOf<Int?>(null) }
    if (api != null) galleryAt?.let { ImageGallery(gallery, it, api) { galleryAt = null } }
    Column(modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        MarkdownBlocks(blocks, onToggle) { b -> NoteImage(b.alt, b.url, api) { galleryAt = blocks.filterIsInstance<Block.Image>().indexOfFirst { it === b } } }
    }
}

/** The blocks, into the caller's column. Without [links] a link is its text only; without [onToggle] a checkbox is inert. */
@Composable
fun MarkdownBlocks(blocks: List<Block>, onToggle: ((Int) -> Unit)?, links: Boolean = true, image: @Composable (Block.Image) -> Unit) {
    for (b in blocks) when (b) {
        is Block.Heading -> Text(
            spans(b.spans, links),
            style = when (b.level) {
                1 -> MaterialTheme.typography.headlineMedium
                2 -> MaterialTheme.typography.headlineSmall
                3 -> MaterialTheme.typography.titleLarge
                else -> MaterialTheme.typography.titleMedium
            },
            fontWeight = FontWeight.Bold
        )
        is Block.Para -> Text(spans(b.spans, links), style = MaterialTheme.typography.bodyLarge)
        is Block.Bullet -> Row(Modifier.padding(start = (b.indent * 16).dp)) {
            Text("\u2022 ", style = MaterialTheme.typography.bodyLarge)
            Text(spans(b.spans, links), style = MaterialTheme.typography.bodyLarge)
        }
        is Block.Numbered -> Row(Modifier.padding(start = (b.indent * 16).dp)) {
            Text(b.number + ". ", style = MaterialTheme.typography.bodyLarge)
            Text(spans(b.spans, links), style = MaterialTheme.typography.bodyLarge)
        }
        is Block.Check -> Row(Modifier.padding(start = (b.indent * 16).dp), verticalAlignment = Alignment.CenterVertically) {
            Checkbox(b.checked, onToggle?.let { toggle -> { _: Boolean -> toggle(b.line) } })
            Text(spans(b.spans, links), style = MaterialTheme.typography.bodyLarge)
        }
        is Block.Quote -> Row(Modifier.height(IntrinsicSize.Min)) {
            Box(Modifier.width(3.dp).fillMaxHeight().background(MaterialTheme.colorScheme.outline))
            Text(spans(b.spans, links), Modifier.padding(start = 10.dp), style = MaterialTheme.typography.bodyLarge, fontStyle = FontStyle.Italic)
        }
        is Block.Code -> Text(
            b.text,
            Modifier.fillMaxWidth()
                .background(MaterialTheme.colorScheme.surfaceVariant, RoundedCornerShape(6.dp))
                .horizontalScroll(rememberScrollState())
                .padding(10.dp),
            fontFamily = FontFamily.Monospace,
            style = MaterialTheme.typography.bodyMedium,
            softWrap = false
        )
        is Block.Image -> image(b)
        Block.Rule -> HorizontalDivider(Modifier.padding(vertical = 4.dp))
    }
}

@Composable
private fun spans(list: List<Span>, links: Boolean): AnnotatedString {
    val codeBg = MaterialTheme.colorScheme.surfaceVariant
    val linkColor = MaterialTheme.colorScheme.primary
    return buildAnnotatedString {
        for (s in list) {
            val style = SpanStyle(
                fontWeight = if (s.bold) FontWeight.Bold else null,
                fontStyle = if (s.italic) FontStyle.Italic else null,
                fontFamily = if (s.code) FontFamily.Monospace else null,
                background = if (s.code) codeBg else Color.Unspecified
            )
            if (s.link != null && links) {
                val linkStyle = TextLinkStyles(SpanStyle(color = linkColor, textDecoration = TextDecoration.Underline))
                withLink(LinkAnnotation.Url(s.link, linkStyle)) { withStyle(style) { append(s.text) } }
            } else withStyle(style) { append(s.text) }
        }
    }
}

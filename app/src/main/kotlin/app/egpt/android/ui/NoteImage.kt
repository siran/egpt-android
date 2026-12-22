package app.egpt.android.ui

import android.graphics.Bitmap
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.LinkAnnotation
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextLinkStyles
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.withLink
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import app.egpt.android.data.NoteImages
import app.egpt.android.net.NodeApi
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** A note's image: a placeholder while loading, the picture (tap: full screen), or the plain link when it cannot be had. */
@Composable
fun NoteImage(alt: String, target: String, api: NodeApi?) {
    val ctx = LocalContext.current
    val base = api?.baseUrl.orEmpty()
    var bmp by remember(base, target) { mutableStateOf<Bitmap?>(if (api != null) NoteImages.cached(base, target) else null) }
    var failed by remember(base, target) { mutableStateOf(api == null) }
    var full by remember { mutableStateOf(false) }
    LaunchedEffect(base, target) {
        if (api != null && bmp == null) {
            val w = ctx.resources.displayMetrics.widthPixels
            val r = withContext(Dispatchers.IO) { NoteImages.load(ctx, api, target, w) }
            if (r != null) bmp = r else failed = true
        }
    }
    val shape = RoundedCornerShape(8.dp)
    val b = bmp
    when {
        b != null -> {
            Image(
                b.asImageBitmap(), alt,
                Modifier.fillMaxWidth().heightIn(max = 320.dp).clip(shape).clickable { full = true },
                contentScale = ContentScale.Fit, alignment = Alignment.CenterStart
            )
            if (full) FullImage(b, alt) { full = false }
        }
        failed -> {
            val color = MaterialTheme.colorScheme.primary
            Text(
                buildAnnotatedString {
                    withLink(LinkAnnotation.Url(target, TextLinkStyles(SpanStyle(color = color, textDecoration = TextDecoration.Underline)))) {
                        append("\uD83D\uDDBC " + alt.ifEmpty { "image" })
                    }
                },
                style = MaterialTheme.typography.bodyLarge
            )
        }
        else -> Box(
            Modifier.fillMaxWidth().height(120.dp).clip(shape).background(MaterialTheme.colorScheme.surfaceVariant),
            contentAlignment = Alignment.Center
        ) { CircularProgressIndicator(Modifier.size(28.dp)) }
    }
}

@Composable
private fun FullImage(bmp: Bitmap, alt: String, close: () -> Unit) {
    Dialog(onDismissRequest = close, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        var scale by remember { mutableFloatStateOf(1f) }
        var offset by remember { mutableStateOf(Offset.Zero) }
        Box(
            Modifier.fillMaxSize().background(Color.Black)
                .pointerInput(Unit) { detectTapGestures(onTap = { close() }, onDoubleTap = { scale = 1f; offset = Offset.Zero }) }
                .pointerInput(Unit) {
                    detectTransformGestures { _, pan, zoom, _ ->
                        scale = (scale * zoom).coerceIn(1f, 6f)
                        offset = if (scale == 1f) Offset.Zero else offset + pan
                    }
                },
            contentAlignment = Alignment.Center
        ) {
            Image(
                bmp.asImageBitmap(), alt,
                Modifier.fillMaxSize().graphicsLayer(scaleX = scale, scaleY = scale, translationX = offset.x, translationY = offset.y),
                contentScale = ContentScale.Fit
            )
        }
    }
}

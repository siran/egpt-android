package app.egpt.android.ui

import android.graphics.Bitmap
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculatePan
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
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
import androidx.compose.runtime.DisposableEffect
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
import androidx.compose.ui.input.pointer.positionChanged
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.LinkAnnotation
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextLinkStyles
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withLink
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import app.egpt.android.data.NoteImages
import app.egpt.android.net.NodeApi
import app.egpt.android.notes.GalleryImage
import app.egpt.android.notes.GalleryLogic
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** A note's image: a placeholder while loading, the picture (tap: gallery), or the plain link when it cannot be had. */
@Composable
fun NoteImage(alt: String, target: String, api: NodeApi?, onOpen: () -> Unit) {
    val ctx = LocalContext.current
    val base = api?.baseUrl.orEmpty()
    var bmp by remember(base, target) { mutableStateOf<Bitmap?>(if (api != null) NoteImages.cached(base, target) else null) }
    var failed by remember(base, target) { mutableStateOf(api == null) }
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
                Modifier.fillMaxWidth().heightIn(max = 320.dp).clip(shape).clickable(onClick = onOpen),
                contentScale = ContentScale.Fit, alignment = Alignment.CenterStart
            )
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

/** Full-screen pictures to swipe through, starting at [start]; swiping is off while the current one is zoomed in. */
@Composable
fun ImageGallery(images: List<GalleryImage>, start: Int, api: NodeApi, close: () -> Unit) {
    if (images.isEmpty()) return
    Dialog(onDismissRequest = close, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        val pager = rememberPagerState(initialPage = GalleryLogic.clamp(start, images.size)) { images.size }
        var zoomed by remember { mutableStateOf(false) }
        Box(Modifier.fillMaxSize().background(Color.Black)) {
            HorizontalPager(pager, Modifier.fillMaxSize(), userScrollEnabled = !zoomed, key = { it }) { page ->
                GalleryPage(images[page].target, api, onZoomed = { zoomed = it }, close = close)
            }
            val label = images[GalleryLogic.clamp(pager.currentPage, images.size)].label
            Column(
                Modifier.align(Alignment.BottomCenter).fillMaxWidth().background(Color(0x66000000)).padding(12.dp),
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                if (label.isNotBlank()) Text(label, color = Color.White, style = MaterialTheme.typography.bodyMedium, maxLines = 3, overflow = TextOverflow.Ellipsis)
                if (images.size > 1) Text(GalleryLogic.counter(pager.currentPage, images.size), color = Color.White, style = MaterialTheme.typography.labelMedium)
            }
        }
    }
}

@Composable
private fun GalleryPage(target: String, api: NodeApi, onZoomed: (Boolean) -> Unit, close: () -> Unit) {
    val ctx = LocalContext.current
    var bmp by remember(target) { mutableStateOf(NoteImages.cached(api.baseUrl, target)) }
    var failed by remember(target) { mutableStateOf(false) }
    LaunchedEffect(target) {
        val full = minOf(maxOf(ctx.resources.displayMetrics.widthPixels, ctx.resources.displayMetrics.heightPixels) * 2, 4096)
        val r = withContext(Dispatchers.IO) { NoteImages.load(ctx, api, target, full) }
        if (r != null) bmp = r else if (bmp == null) failed = true
    }
    val b = bmp
    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        when {
            b != null -> ZoomableImage(b, onZoomed, close)
            failed -> Text("\uD83D\uDDBC", color = Color.White, style = MaterialTheme.typography.headlineMedium, modifier = Modifier.clickable(onClick = close))
            else -> CircularProgressIndicator(color = Color.White)
        }
    }
}

/** Pinch-zoom and pan, double-tap to reset, tap to close. A one-finger drag at 1x is left alone so the pager can take it. */
@Composable
private fun ZoomableImage(bmp: Bitmap, onZoomed: (Boolean) -> Unit, close: () -> Unit) {
    var scale by remember { mutableFloatStateOf(1f) }
    var offset by remember { mutableStateOf(Offset.Zero) }
    LaunchedEffect(scale > 1f) { onZoomed(scale > 1f) }
    DisposableEffect(Unit) { onDispose { onZoomed(false) } }
    Image(
        bmp.asImageBitmap(), null,
        Modifier.fillMaxSize()
            .pointerInput(Unit) { detectTapGestures(onTap = { close() }, onDoubleTap = { scale = 1f; offset = Offset.Zero }) }
            .pointerInput(Unit) {
                awaitEachGesture {
                    awaitFirstDown(requireUnconsumed = false)
                    do {
                        val ev = awaitPointerEvent()
                        if (scale > 1f || ev.changes.count { it.pressed } > 1) {
                            scale = (scale * ev.calculateZoom()).coerceIn(1f, 6f)
                            offset = if (scale == 1f) Offset.Zero else offset + ev.calculatePan()
                            ev.changes.forEach { if (it.positionChanged()) it.consume() }
                        }
                    } while (ev.changes.any { it.pressed })
                }
            }
            .graphicsLayer(scaleX = scale, scaleY = scale, translationX = offset.x, translationY = offset.y),
        contentScale = ContentScale.Fit
    )
}

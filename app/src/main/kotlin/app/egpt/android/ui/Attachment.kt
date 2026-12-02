package app.egpt.android.ui

import androidx.compose.foundation.Image
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.unit.dp
import app.egpt.android.AppViewModel
import app.egpt.android.net.FileInfo

private fun glyph(f: FileInfo): String = when {
    f.mime.startsWith("image/") -> "🖼"
    f.mime.startsWith("video/") -> "🎞"
    f.mime.startsWith("audio/") -> "🎵"
    f.name.endsWith(".apk", true) -> "📦"
    else -> "📄"
}

fun humanSize(n: Long): String = when {
    n >= 1048576 -> "%.1f MB".format(n / 1048576.0)
    n >= 1024 -> "%.0f KB".format(n / 1024.0)
    else -> "$n B"
}

@Composable
fun Attachment(vm: AppViewModel, f: FileInfo) {
    val isImage = f.mime.startsWith("image/") && !f.mime.contains("svg")
    Column(Modifier.clickable { vm.openFile(f) }) {
        if (isImage) {
            val bmp: ImageBitmap? by produceState<ImageBitmap?>(null, f.id) { value = vm.thumbnail(f)?.asImageBitmap() }
            bmp?.let {
                Image(
                    it, contentDescription = f.name, contentScale = ContentScale.Fit,
                    modifier = Modifier.fillMaxWidth().heightIn(max = 240.dp).clip(RoundedCornerShape(8.dp))
                )
            }
        }
        Row(Modifier.padding(top = if (isImage) 6.dp else 0.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(glyph(f), style = MaterialTheme.typography.titleLarge)
            Column(Modifier.padding(start = 8.dp)) {
                Text(f.name, style = MaterialTheme.typography.bodyMedium, maxLines = 2)
                Text(humanSize(f.size), style = MaterialTheme.typography.labelSmall)
            }
        }
    }
}

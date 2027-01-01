package app.egpt.android.ui

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.addPathNodes
import androidx.compose.ui.unit.dp

/** The Material icons material-icons-core lacks, as their path data. */
internal object AppIcons {
    private fun of(name: String, path: String): Lazy<ImageVector> = lazy {
        ImageVector.Builder(name, 24.dp, 24.dp, 24f, 24f).addPath(addPathNodes(path), fill = SolidColor(Color.Black)).build()
    }

    /** A conversation's network, as the web's net.js draws it (16x16). */
    fun network(surface: String): ImageVector = when {
        surface.startsWith("whatsapp") -> whatsApp
        surface.startsWith("telegram") -> telegram
        surface.startsWith("matrix") -> matrix
        surface.startsWith("app") -> appNet
        else -> otherNet
    }

    private fun net(name: String, line: String? = null, solid: String? = null): Lazy<ImageVector> = lazy {
        ImageVector.Builder(name, 16.dp, 16.dp, 16f, 16f).apply {
            if (line != null) addPath(addPathNodes(line), stroke = SolidColor(Color.Black), strokeLineWidth = 1.5f, strokeLineCap = StrokeCap.Round, strokeLineJoin = StrokeJoin.Round)
            if (solid != null) addPath(addPathNodes(solid), fill = SolidColor(Color.Black))
        }.build()
    }

    private val whatsApp by net(
        "WhatsApp", "M8 1.8a6.2 6.2 0 0 0-5.3 9.4L1.8 14.2l3.1-.8A6.2 6.2 0 1 0 8 1.8z",
        "M5.6 5.4c.3 2.2 2.4 4.2 4.7 4.6l.8-1.2-1.6-.8-.7.6c-.8-.3-1.5-1-1.8-1.8l.6-.7-.8-1.6z"
    )
    private val telegram by net("Telegram", solid = "M14.4 2.2 1.6 7.3l3.8 1.5 1.3 4 2-2.2 3.3 2.4zM5.4 8.8l6.6-4.5-5.3 5.6")
    private val appNet by net("App", "M4,1.8h8v12.4h-8z", "M7.1,11.8a0.9,0.9 0 1,0 1.8,0a0.9,0.9 0 1,0 -1.8,0z")
    private val matrix by net("Matrix", "M5 2H2.6v12H5M11 2h2.4v12H11", "M6.4,8a1.6,1.6 0 1,0 3.2,0a1.6,1.6 0 1,0 -3.2,0z")
    private val otherNet by net("Chat", "M2 3h12v8H7l-3 3v-3H2z")

    val Copy by of("Copy", "M16,1H4C2.9,1 2,1.9 2,3v14h2V3h12V1zM19,5H8C6.9,5 6,5.9 6,7v14c0,1.1 0.9,2 2,2h11c1.1,0 2,-0.9 2,-2V7C21,5.9 20.1,5 19,5zM19,21H8V7h11V21z")
    val Note by of("Note", "M14,2H6C4.9,2 4,2.9 4,4v16c0,1.1 0.9,2 2,2h12c1.1,0 2,-0.9 2,-2V8L14,2zM16,18H8v-2h8V18zM16,14H8v-2h8V14zM13,9V3.5L18.5,9H13z")
    val Book by of("Book", "M18,2H6C4.9,2 4,2.9 4,4v16c0,1.1 0.9,2 2,2h12c1.1,0 2,-0.9 2,-2V4C20,2.9 19.1,2 18,2zM6,4h5v8l-2.5,-1.5L6,12V4z")
    val Link by of("Link", "M3.9,12c0,-1.71 1.39,-3.1 3.1,-3.1h4V7H7c-2.76,0 -5,2.24 -5,5s2.24,5 5,5h4v-1.9H7C5.29,15.1 3.9,13.71 3.9,12zM8,13h8v-2H8V13zM17,7h-4v1.9h4c1.71,0 3.1,1.39 3.1,3.1s-1.39,3.1 -3.1,3.1h-4V17h4c2.76,0 5,-2.24 5,-5S19.76,7 17,7z")
    val Pin by of("Pin", "M16,9V4h1c0.55,0 1,-0.45 1,-1s-0.45,-1 -1,-1H7C6.45,2 6,2.45 6,3s0.45,1 1,1h1v5c0,1.66 -1.34,3 -3,3v2h5.97v7l1,1 1,-1v-7H19v-2C17.34,12 16,10.66 16,9z")
    val OpenInNew by of("OpenInNew", "M19,19H5V5h7V3H5c-1.11,0 -2,0.9 -2,2v14c0,1.1 0.89,2 2,2h14c1.1,0 2,-0.9 2,-2v-7h-2V19zM14,3v2h3.59l-9.83,9.83 1.41,1.41L19,6.41V10h2V3H14z")
    val Clock by of("Clock", "M11.99,2C6.47,2 2,6.48 2,12s4.47,10 9.99,10C17.52,22 22,17.52 22,12S17.52,2 11.99,2zM12,20c-4.42,0 -8,-3.58 -8,-8s3.58,-8 8,-8 8,3.58 8,8 -3.58,8 -8,8zM12.5,7H11v6l5.25,3.15 0.75,-1.23 -4.5,-2.67z")
    val Mic by of("Mic", "M12,14c1.66,0 2.99,-1.34 2.99,-3L15,5c0,-1.66 -1.34,-3 -3,-3S9,3.34 9,5v6c0,1.66 1.34,3 3,3zM17.3,11c0,3 -2.54,5.1 -5.3,5.1S6.7,14 6.7,11H5c0,3.41 2.72,6.23 6,6.72V21h2v-3.28c3.28,-0.48 6,-3.3 6,-6.72H17.3z")
    val Image by of("Image", "M21,19V5c0,-1.1 -0.9,-2 -2,-2H5c-1.1,0 -2,0.9 -2,2v14c0,1.1 0.9,2 2,2h14c1.1,0 2,-0.9 2,-2zM8.5,13.5l2.5,3.01L14.5,12l4.5,6H5l3.5,-4.5z")
    val Camera by of("Camera", "M8.8,12a3.2,3.2 0,1 0,6.4 0a3.2,3.2 0,1 0,-6.4 0zM9,2L7.17,4H4c-1.1,0 -2,0.9 -2,2v12c0,1.1 0.9,2 2,2h16c1.1,0 2,-0.9 2,-2V6c0,-1.1 -0.9,-2 -2,-2h-3.17L15,2H9zM12,17c-2.76,0 -5,-2.24 -5,-5s2.24,-5 5,-5 5,2.24 5,5 -2.24,5 -5,5z")
    val Video by of("Video", "M17,10.5V7c0,-0.55 -0.45,-1 -1,-1H4c-0.55,0 -1,0.45 -1,1v10c0,0.55 0.45,1 1,1h12c0.55,0 1,-0.45 1,-1v-3.5l4,4v-11l-4,4z")
}

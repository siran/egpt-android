package app.egpt.android.ui

import android.app.Activity
import android.app.UiModeManager
import android.content.Context
import android.content.res.Configuration
import android.graphics.drawable.ColorDrawable
import android.os.Build
import android.content.ContextWrapper
import android.graphics.Color as AColor
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext

/** The theme choices, observable: [set] writes them to [UiPrefs] and every [EgptTheme] recomposes at once. */
object ThemeState {
    data class Choice(val mode: String, val accent: String, val accent2: String)

    private var state by mutableStateOf<Choice?>(null)

    fun choice(c: Context): Choice = state ?: read(c).also { state = it }

    private fun read(c: Context) = Choice(ThemeLogic.mode(UiPrefs.themeMode(c)), UiPrefs.accent(c), UiPrefs.accent2(c))

    fun set(c: Context, mode: String, accent: String, accent2: String) {
        UiPrefs.setTheme(c, mode, accent, accent2)
        state = read(c)
        applyNightMode(c)
    }

    /**
     * Makes the window theme (values / values-night) follow the app's choice, not the phone's, so the first frame has the right colour.
     * API 31+: the system's night mode for this app. Older, and for the coffee looks: [paintWindow] from each activity.
     */
    fun applyNightMode(c: Context) {
        if (Build.VERSION.SDK_INT < 31) return
        try {
            c.getSystemService(UiModeManager::class.java)?.setApplicationNightMode(ThemeLogic.nightMode(UiPrefs.themeMode(c)))
        } catch (_: Exception) {}
    }

    /** The window's own background where the window theme has not got it, before setContent. */
    fun paintWindow(a: Activity) {
        val mode = UiPrefs.themeMode(a)
        // API 31+: the window theme is right for Milk and Night; a coffee look is painted on every API.
        if (Build.VERSION.SDK_INT >= 31 && mode !in ThemeLogic.looks) return
        val phoneDark = (a.resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) == Configuration.UI_MODE_NIGHT_YES
        paint(a, ThemeLogic.windowBackground(mode, phoneDark))
    }

    fun paint(a: Activity, rgb: Int) = a.window.setBackgroundDrawable(ColorDrawable(0xFF000000.toInt() or rgb))
}

/** The one theme of the app: the look chosen in Settings, accent as primary, second accent as secondary/tertiary. */
@Composable
fun EgptTheme(content: @Composable () -> Unit) {
    val ctx = LocalContext.current
    val ch = ThemeState.choice(ctx)
    val systemDark = isSystemInDarkTheme()
    val dark = ThemeLogic.isDark(ch.mode, systemDark)
    val look = ThemeLogic.looks[ch.mode]
    // A picked accent in a coffee look is moved only as far as it takes to read there.
    fun picked(hex: String, min: Double): Int? =
        if (look == null) ThemeLogic.accentFor(hex, dark)
        else if (hex.isEmpty()) null else ThemeLogic.readable(ThemeLogic.toInt(hex), look.panel, min)
    val primary = picked(ch.accent, 3.0)
    val second = picked(ch.accent2, 3.0)
    var s = if (look != null) schemeOf(look) else if (dark) darkColorScheme() else lightColorScheme()
    if (primary != null) {
        // Material draws primary as text too.
        val ink = if (look == null) primary else ThemeLogic.readable(primary, look.card, 4.5)
        s = s.copy(primary = rgb(ink), onPrimary = rgb(ThemeLogic.onColor(ink)))
        if (look != null) s = s.copy(primaryContainer = rgb(primary), onPrimaryContainer = rgb(ThemeLogic.onColor(primary)), surfaceTint = rgb(primary))
    }
    if (second != null) s = s.copy(
        secondary = rgb(second), onSecondary = rgb(ThemeLogic.onColor(second)),
        tertiary = rgb(second), onTertiary = rgb(ThemeLogic.onColor(second))
    )
    // The bars follow the chosen mode, not only the phone's.
    val activity = ctx.findComponentActivity()
    DisposableEffect(activity, dark, ch.mode) {
        activity?.let { ThemeState.paint(it, ThemeLogic.windowBackground(ch.mode, systemDark)) }
        activity?.enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.auto(AColor.TRANSPARENT, AColor.TRANSPARENT) { dark },
            navigationBarStyle = SystemBarStyle.auto(AColor.TRANSPARENT, AColor.TRANSPARENT) { dark }
        )
        onDispose { }
    }
    MaterialTheme(colorScheme = s, content = content)
}

private fun rgb(v: Int) = Color(0xFF000000.toInt() or v)

private fun schemeOf(l: ThemeLogic.Look): ColorScheme = (if (l.dark) darkColorScheme() else lightColorScheme()).copy(
    primary = rgb(l.link), onPrimary = rgb(l.onAccent),
    primaryContainer = rgb(l.accent), onPrimaryContainer = rgb(l.onAccent), inversePrimary = rgb(l.accent),
    secondary = rgb(l.accent2), onSecondary = rgb(l.onAccent2),
    secondaryContainer = rgb(l.card), onSecondaryContainer = rgb(l.text),
    tertiary = rgb(l.accent2), onTertiary = rgb(l.onAccent2),
    tertiaryContainer = rgb(l.card), onTertiaryContainer = rgb(l.text),
    background = rgb(l.panel), onBackground = rgb(l.text),
    surface = rgb(l.panel), onSurface = rgb(l.text),
    surfaceVariant = rgb(l.card), onSurfaceVariant = rgb(l.muted),
    surfaceDim = rgb(l.field), surfaceBright = rgb(l.card),
    surfaceContainerLowest = rgb(l.panel), surfaceContainerLow = rgb(l.panel), surfaceContainer = rgb(l.field),
    surfaceContainerHigh = rgb(l.field), surfaceContainerHighest = rgb(l.card),
    surfaceTint = rgb(l.accent), outline = rgb(l.muted), outlineVariant = rgb(l.border),
    inverseSurface = rgb(l.text), inverseOnSurface = rgb(l.panel),
    error = rgb(l.error), onError = rgb(l.errorBack), errorContainer = rgb(l.errorBack), onErrorContainer = rgb(l.error)
)

private tailrec fun Context.findComponentActivity(): ComponentActivity? = when (this) {
    is ComponentActivity -> this
    is ContextWrapper -> baseContext.findComponentActivity()
    else -> null
}

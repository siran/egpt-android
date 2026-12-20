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
     * API 31+: the system's night mode for this app. Older: [paintWindow] from each activity.
     */
    fun applyNightMode(c: Context) {
        if (Build.VERSION.SDK_INT < 31) return
        try {
            c.getSystemService(UiModeManager::class.java)?.setApplicationNightMode(ThemeLogic.nightMode(UiPrefs.themeMode(c)))
        } catch (_: Exception) {}
    }

    /** Below API 31: the window's own background in the resolved mode, before setContent. */
    fun paintWindow(a: Activity) {
        if (Build.VERSION.SDK_INT >= 31) return
        val phoneDark = (a.resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) == Configuration.UI_MODE_NIGHT_YES
        val dark = ThemeLogic.isDark(UiPrefs.themeMode(a), phoneDark)
        a.window.setBackgroundDrawable(ColorDrawable(0xFF000000.toInt() or ThemeLogic.windowBackground(dark)))
    }
}

/** The one theme of the app: light/dark by the mode in Settings, accent as primary, second accent as secondary/tertiary. */
@Composable
fun EgptTheme(content: @Composable () -> Unit) {
    val ctx = LocalContext.current
    val ch = ThemeState.choice(ctx)
    val dark = ThemeLogic.isDark(ch.mode, isSystemInDarkTheme())
    val scheme = if (dark) darkColorScheme() else lightColorScheme()
    val primary = ThemeLogic.accentFor(ch.accent, dark)
    val second = ThemeLogic.accentFor(ch.accent2, dark)
    var s = scheme
    if (primary != null) s = s.copy(primary = rgb(primary), onPrimary = rgb(ThemeLogic.onColor(primary)))
    if (second != null) s = s.copy(
        secondary = rgb(second), onSecondary = rgb(ThemeLogic.onColor(second)),
        tertiary = rgb(second), onTertiary = rgb(ThemeLogic.onColor(second))
    )
    // The bars follow the chosen mode, not only the phone's.
    val activity = ctx.findComponentActivity()
    DisposableEffect(activity, dark) {
        activity?.enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.auto(AColor.TRANSPARENT, AColor.TRANSPARENT) { dark },
            navigationBarStyle = SystemBarStyle.auto(AColor.TRANSPARENT, AColor.TRANSPARENT) { dark }
        )
        onDispose { }
    }
    MaterialTheme(colorScheme = s, content = content)
}

private fun rgb(v: Int) = Color(0xFF000000.toInt() or v)

private tailrec fun Context.findComponentActivity(): ComponentActivity? = when (this) {
    is ComponentActivity -> this
    is ContextWrapper -> baseContext.findComponentActivity()
    else -> null
}

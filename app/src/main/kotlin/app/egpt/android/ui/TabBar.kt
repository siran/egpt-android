package app.egpt.android.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Badge
import androidx.compose.material3.BadgedBox
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ProvideTextStyle
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import org.json.JSONArray
import org.json.JSONObject

/** One tab of the bottom bar; [badge] 0 shows none. */
data class BarTab(val key: String, val label: String, val badge: Int = 0)

/** The bottom bar, text only (NavigationBar is a fixed 80dp tall): 52dp plus the system inset. The Chats page draws its twin. */
@Composable
internal fun AppTabBar(tabs: List<BarTab>, selected: String, onPick: (String) -> Unit) {
    Surface(color = MaterialTheme.colorScheme.surfaceContainer) {
        Row(Modifier.windowInsetsPadding(WindowInsets.navigationBars).fillMaxWidth().height(52.dp).selectableGroup()) {
            tabs.forEach { t -> Item(t, t.key == selected) { onPick(t.key) } }
        }
    }
}

@Composable
private fun RowScope.Item(tab: BarTab, selected: Boolean, onClick: () -> Unit) {
    Box(Modifier.weight(1f).fillMaxHeight().selectable(selected, onClick = onClick, role = Role.Tab), contentAlignment = Alignment.Center) {
        val pill = if (selected) MaterialTheme.colorScheme.secondaryContainer else Color.Transparent
        val ink = if (selected) MaterialTheme.colorScheme.onSecondaryContainer else MaterialTheme.colorScheme.onSurfaceVariant
        Box(Modifier.clip(RoundedCornerShape(16.dp)).background(pill).padding(horizontal = 14.dp, vertical = 6.dp)) {
            CompositionLocalProvider(LocalContentColor provides ink) {
                ProvideTextStyle(MaterialTheme.typography.labelLarge.copy(fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium)) {
                    if (tab.badge > 0) BadgedBox(badge = { Badge { Text("${tab.badge}") } }) { Text(tab.label, maxLines = 1) }
                    else Text(tab.label, maxLines = 1)
                }
            }
        }
    }
}

/** The bar as it is now, for the page: the WebView's height when it reaches the window's bottom, and the navigation inset. */
data class BarSpec(val tabs: List<BarTab>, val selected: String, val heightPx: Int, val insetPx: Int)

/**
 * What the page needs to draw [AppTabBar] itself (egptNative.tabs()). Lengths are dp, the page's CSS px; [height] is the
 * WebView's when it reaches the window's bottom, [inset] the system's navigation bar inside it.
 */
internal fun pageBarJson(
    tabs: List<BarTab>, selected: String, colors: Map<String, Int>, height: Float, inset: Float,
    size: Float, line: Float, spacing: Float
): String = JSONObject()
    .put("tabs", JSONArray(tabs.map { JSONObject().put("key", it.key).put("label", it.label).put("badge", it.badge) }))
    .put("on", selected)
    .put("colors", JSONObject(colors.mapValues { ThemeLogic.toHex(it.value) }))
    .put("height", height.toDouble()).put("inset", inset.toDouble())
    .put("size", size.toDouble()).put("line", line.toDouble()).put("spacing", spacing.toDouble())
    .toString()

/** [pageBarJson] in the theme's colours and label style; "" until the WebView's [heightPx] is known. */
@Composable
internal fun pageBar(spec: BarSpec, textZoom: Int): String {
    if (spec.heightPx <= 0) return ""
    val c = MaterialTheme.colorScheme
    val label = MaterialTheme.typography.labelLarge
    val density = LocalDensity.current
    // The WebView scales the page's text by its own zoom, so that is taken out here.
    fun text(v: TextUnit) = with(density) { v.toDp().value } * 100f / textZoom
    return pageBarJson(
        spec.tabs, spec.selected,
        mapOf(
            "bar" to c.surfaceContainer, "pill" to c.secondaryContainer, "onPill" to c.onSecondaryContainer,
            "ink" to c.onSurfaceVariant, "badge" to c.error, "onBadge" to c.onError, "back" to c.background
        ).mapValues { it.value.toArgb() },
        spec.heightPx / density.density, spec.insetPx / density.density,
        text(label.fontSize), text(label.lineHeight), text(label.letterSpacing)
    )
}

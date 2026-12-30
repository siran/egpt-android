package app.egpt.android.ui

import androidx.compose.foundation.background
import androidx.compose.material3.Scaffold
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Column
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
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp

/** One tab of the bottom bar; [badge] 0 shows none. */
data class BarTab(val key: String, val label: String, val badge: Int = 0)

/**
 * The app's frame. The tab bar is part of it on every tab, whatever the content is doing: only a [detail] screen on top
 * goes without. The content ends above the bar, or on the keyboard, which covers it.
 */
@Composable
internal fun AppFrame(
    tabs: List<BarTab>, selected: String, detail: Boolean, onPick: (String) -> Unit,
    snackbar: @Composable () -> Unit = {}, content: @Composable ColumnScope.() -> Unit
) {
    Scaffold(snackbarHost = snackbar, bottomBar = { if (!detail) AppTabBar(tabs, selected, onPick) }) { pad ->
        Column(Modifier.fillMaxSize().padding(pad).consumeWindowInsets(pad).imePadding(), content = content)
    }
}

/** The bottom bar, text only (NavigationBar is a fixed 80dp tall): 52dp plus the system inset. */
@Composable
private fun AppTabBar(tabs: List<BarTab>, selected: String, onPick: (String) -> Unit) {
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

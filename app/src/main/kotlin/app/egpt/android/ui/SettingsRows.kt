package app.egpt.android.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.painter.Painter
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp

internal val DotUp: Color @Composable get() = dotColor(ThemeLogic.looks[ThemeState.choice(LocalContext.current).mode]?.ok ?: 0x2FA35A)
internal val DotDown: Color @Composable get() = dotColor(ThemeLogic.looks[ThemeState.choice(LocalContext.current).mode]?.warn ?: 0xD99A00)

private fun dotColor(rgb: Int) = Color(0xFF000000.toInt() or rgb)

/** A rounded group of rows. */
@Composable
internal fun SettingsCard(content: @Composable ColumnScope.() -> Unit) {
    Surface(Modifier.fillMaxWidth(), shape = RoundedCornerShape(16.dp), color = MaterialTheme.colorScheme.surfaceContainer) {
        Column(content = content)
    }
}

@Composable
internal fun RowDivider() = HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)

@Composable
internal fun Dot(color: Color, size: Int = 8) = Box(Modifier.size(size.dp).clip(CircleShape).background(color))

/** A row of a card: icon, title, the current [value] under it (behind [dot]), and a chevron when it opens something. */
@Composable
internal fun CardRow(
    title: String, value: String = "", icon: Painter? = null, dot: Color? = null, titleColor: Color = Color.Unspecified,
    onClick: (() -> Unit)? = null, trailing: @Composable () -> Unit = {}
) {
    val tap = if (onClick != null) Modifier.clickable(onClick = onClick) else Modifier
    Row(
        Modifier.fillMaxWidth().heightIn(min = 56.dp).then(tap).padding(horizontal = 16.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        if (icon != null) Box(
            Modifier.padding(end = 12.dp).size(36.dp).clip(RoundedCornerShape(10.dp)).background(MaterialTheme.colorScheme.secondaryContainer),
            contentAlignment = Alignment.Center
        ) { Icon(icon, contentDescription = null, modifier = Modifier.size(20.dp), tint = MaterialTheme.colorScheme.onSecondaryContainer) }
        Column(Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.titleMedium, color = titleColor)
            if (value.isNotEmpty()) Row(verticalAlignment = Alignment.CenterVertically) {
                if (dot != null) Box(Modifier.padding(end = 6.dp)) { Dot(dot) }
                Text(value, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
        trailing()
        if (onClick != null) Text("\u203A", modifier = Modifier.padding(start = 8.dp), style = MaterialTheme.typography.titleMedium)
    }
}

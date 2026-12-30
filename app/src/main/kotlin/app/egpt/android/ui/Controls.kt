package app.egpt.android.ui

import app.egpt.android.notes.ChipLogic
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.ui.semantics.Role
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

/** The muted colour for text on the background and on a card: the theme's, moved only as far as 4.5:1 takes. */
@Composable
internal fun mutedInk(): Color {
    val s = MaterialTheme.colorScheme
    return Color(0xFF000000.toInt() or ThemeLogic.mutedOn(s.onSurfaceVariant.toArgb() and 0xFFFFFF, s.surfaceContainer.toArgb() and 0xFFFFFF, s.background.toArgb() and 0xFFFFFF))
}

/** What fills the chosen chip and the + button, with the colour drawn on it: the accent, as the web's --accent. */
@Composable
internal fun accentFill(): Pair<Color, Color> {
    val s = MaterialTheme.colorScheme
    val coffee = ThemeState.choice(LocalContext.current).mode in ThemeLogic.looks
    return if (coffee) s.primaryContainer to s.onPrimaryContainer else s.primary to s.onPrimary
}

/** The search pill, as the Chats list's: 40dp high in a 48dp touch row. */
@Composable
internal fun SearchPill(
    query: String, onQuery: (String) -> Unit, placeholder: String, clearLabel: String,
    modifier: Modifier = Modifier, fieldModifier: Modifier = Modifier, onClose: (() -> Unit)? = null
) {
    val s = MaterialTheme.colorScheme
    val muted = mutedInk()
    val shape = RoundedCornerShape(20.dp)
    Box(modifier.fillMaxWidth().height(48.dp), contentAlignment = Alignment.Center) {
        Box(Modifier.fillMaxWidth().height(40.dp).background(s.surfaceContainer, shape).border(1.dp, s.outlineVariant, shape))
        BasicTextField(
            value = query, onValueChange = onQuery, singleLine = true,
            textStyle = MaterialTheme.typography.bodyLarge.copy(color = s.onSurface), cursorBrush = SolidColor(s.primary),
            modifier = fieldModifier.fillMaxWidth().height(48.dp),
            decorationBox = { field ->
                Row(Modifier.padding(start = 14.dp), verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Filled.Search, contentDescription = null, modifier = Modifier.size(20.dp), tint = muted)
                    Spacer(Modifier.width(10.dp))
                    Box(Modifier.weight(1f)) {
                        if (query.isEmpty()) Text(placeholder, style = MaterialTheme.typography.bodyLarge, color = muted, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        field()
                    }
                    if (onClose != null || query.isNotEmpty()) IconButton(onClick = onClose ?: { onQuery("") }) {
                        Icon(Icons.Filled.Close, contentDescription = clearLabel, modifier = Modifier.size(20.dp), tint = muted)
                    } else Spacer(Modifier.width(14.dp))
                }
            }
        )
    }
}

/** One choice of a few, filling the width. */
@Composable
internal fun SegmentedSwitch(labels: List<String>, chosen: Int, onPick: (Int) -> Unit, modifier: Modifier = Modifier) {
    val (fill, ink) = accentFill()
    Row(
        modifier.fillMaxWidth().background(MaterialTheme.colorScheme.surfaceContainerHighest, RoundedCornerShape(14.dp))
            .padding(horizontal = 4.dp).selectableGroup()
    ) {
        labels.forEachIndexed { at, label ->
            val on = at == chosen
            // A longer word gets a wider segment, so it fits on a narrow phone with large text.
            Box(Modifier.weight(label.length + 6f).selectable(on, role = Role.Tab) { onPick(at) }.padding(vertical = 4.dp), contentAlignment = Alignment.Center) {
                Box(Modifier.fillMaxWidth().background(if (on) fill else Color.Transparent, RoundedCornerShape(11.dp)).heightIn(min = 40.dp), contentAlignment = Alignment.Center) {
                    Text(
                        label, style = MaterialTheme.typography.titleSmall, maxLines = 1, overflow = TextOverflow.Ellipsis,
                        color = if (on) ink else MaterialTheme.colorScheme.onSurface
                    )
                }
            }
        }
    }
}

/** A filled chip, the chosen one in the accent. */
@Composable
internal fun FilterPill(label: String, selected: Boolean, onClick: () -> Unit, icon: ImageVector? = null) {
    val s = MaterialTheme.colorScheme
    val (fill, ink) = if (selected) accentFill() else s.secondaryContainer to s.onSecondaryContainer
    Surface(selected = selected, onClick = onClick, shape = CircleShape, color = fill, contentColor = ink, border = null as BorderStroke?) {
        Row(Modifier.heightIn(min = 32.dp).padding(horizontal = 14.dp), verticalAlignment = Alignment.CenterVertically) {
            if (icon != null) Icon(icon, contentDescription = null, modifier = Modifier.padding(end = 6.dp).size(16.dp))
            Text(label, style = MaterialTheme.typography.labelLarge, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.widthIn(max = 200.dp))
        }
    }
}

internal class Chip(val key: String, val label: String, val icon: ImageVector? = null)

/** A row of filters: the [chosen] one first, and the row back at its start when one is tapped. */
@Composable
internal fun ChipRow(chips: List<Chip>, chosen: String?, onPick: (Chip) -> Unit, padding: PaddingValues = PaddingValues()) {
    val state = rememberLazyListState()
    LazyRow(state = state, contentPadding = padding, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        items(ChipLogic.chosenFirst(chips) { it.key == chosen }, key = { it.key }) { c ->
            FilterPill(c.label, c.key == chosen, { state.requestScrollToItem(0); onPick(c) }, c.icon)
        }
    }
}

/** The round + at the lower right of a list, as the Chats list's. */
@Composable
internal fun AddButton(label: String, onClick: () -> Unit, modifier: Modifier = Modifier) {
    val (fill, ink) = accentFill()
    FloatingActionButton(onClick = onClick, modifier = modifier, shape = RoundedCornerShape(18.dp), containerColor = fill, contentColor = ink) {
        Icon(Icons.Filled.Add, contentDescription = label, modifier = Modifier.size(28.dp))
    }
}

/** The small muted title of a group of cards. */
@Composable
internal fun GroupTitle(text: String, modifier: Modifier = Modifier, top: Dp = 16.dp) = Text(
    text, style = MaterialTheme.typography.labelLarge, color = mutedInk(),
    modifier = modifier.padding(start = 8.dp, top = top, bottom = 6.dp).semantics { heading() }
)

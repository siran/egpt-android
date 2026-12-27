package app.egpt.android.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import app.egpt.android.AppViewModel
import app.egpt.android.R

internal fun modeLabel(mode: String): Int = when (mode) {
    "light" -> R.string.theme_milk
    "french-toast" -> R.string.theme_french_toast
    "arabic" -> R.string.theme_arabic
    "vienna" -> R.string.theme_vienna
    "italian" -> R.string.theme_italian
    "dark" -> R.string.theme_night
    else -> R.string.theme_system
}

/** A look in small: its background with its accent in the middle; "system" is half Milk, half Night. */
@Composable
private fun LookSwatch(mode: String) {
    val (panel, accent) = when (mode) {
        "light" -> 0xFFFBFE to 0x6750A4   // Milk and Night are Material 3's own schemes
        "dark" -> 0x1C1B1F to 0xD0BCFF
        else -> ThemeLogic.looks[mode]?.let { it.panel to it.accent } ?: (0xFFFBFE to 0x1C1B1F)
    }
    Box(
        Modifier.padding(end = 10.dp).size(22.dp).clip(CircleShape).background(solid(panel))
            .border(1.dp, MaterialTheme.colorScheme.outline, CircleShape),
        contentAlignment = Alignment.Center
    ) {
        if (mode == "system") Box(Modifier.align(Alignment.CenterEnd).width(11.dp).fillMaxHeight().background(solid(accent)))
        else Box(Modifier.size(10.dp).clip(CircleShape).background(solid(accent)))
    }
}

private fun solid(rgb: Int) = Color(0xFF000000.toInt() or rgb)

/** Settings rows for Theme, Accent colour and Second accent colour. Each change is applied at once and the open pages are told. */
@Composable
fun ThemeRows(vm: AppViewModel) {
    val ctx = LocalContext.current
    val ch = ThemeState.choice(ctx)
    var pick by remember { mutableStateOf("") } // "", "mode", "accent", "accent2"

    fun apply(mode: String = ch.mode, accent: String = ch.accent, accent2: String = ch.accent2) {
        pick = ""
        if (mode == ch.mode && accent == ch.accent && accent2 == ch.accent2) return
        ThemeState.set(ctx, mode, accent, accent2)
        vm.themeChanged()
    }

    NavRow(stringResource(R.string.theme), stringResource(modeLabel(ch.mode))) { pick = "mode" }
    NavRow(stringResource(R.string.accent_color), if (ch.accent.isEmpty()) stringResource(R.string.accent_auto) else ch.accent) { pick = "accent" }
    NavRow(stringResource(R.string.accent2_color), if (ch.accent2.isEmpty()) stringResource(R.string.accent_auto) else ch.accent2) { pick = "accent2" }

    when (pick) {
        "mode" -> AlertDialog(
            onDismissRequest = { pick = "" },
            title = { Text(stringResource(R.string.theme)) },
            text = {
                Column(Modifier.verticalScroll(rememberScrollState())) {
                    ThemeLogic.modes.forEach { m ->
                        Row(Modifier.fillMaxWidth().clickable { apply(mode = m) }, verticalAlignment = Alignment.CenterVertically) {
                            RadioButton(selected = m == ch.mode, onClick = { apply(mode = m) })
                            LookSwatch(m)
                            Text(stringResource(modeLabel(m)))
                        }
                    }
                }
            },
            confirmButton = { TextButton(onClick = { pick = "" }) { Text(stringResource(R.string.cancel)) } }
        )
        "accent", "accent2" -> {
            val second = pick == "accent2"
            val cur = if (second) ch.accent2 else ch.accent
            val onPick = { v: String -> if (second) apply(accent2 = v) else apply(accent = v) }
            AlertDialog(
                onDismissRequest = { pick = "" },
                title = { Text(stringResource(if (second) R.string.accent2_color else R.string.accent_color)) },
                text = {
                    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                        Row(Modifier.fillMaxWidth().clickable { onPick("") }, verticalAlignment = Alignment.CenterVertically) {
                            RadioButton(selected = cur.isEmpty(), onClick = { onPick("") })
                            Text(stringResource(R.string.accent_auto))
                        }
                        ThemeLogic.palette.chunked(4).forEach { rowColors ->
                            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                                rowColors.forEach { hex ->
                                    val label = stringResource(R.string.accent_swatch, hex)
                                    Row(
                                        Modifier.size(44.dp).clip(CircleShape)
                                            .background(Color(0xFF000000.toInt() or ThemeLogic.toInt(hex)))
                                            .border(if (hex == cur) 3.dp else 0.dp, MaterialTheme.colorScheme.onSurface, CircleShape)
                                            .clickable { onPick(hex) }
                                            .semantics { contentDescription = label }
                                    ) {}
                                }
                            }
                        }
                    }
                },
                confirmButton = { TextButton(onClick = { pick = "" }) { Text(stringResource(R.string.cancel)) } }
            )
        }
    }
}

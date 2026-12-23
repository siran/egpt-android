package app.egpt.android.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import app.egpt.android.AppViewModel
import app.egpt.android.R
import app.egpt.android.phone.Checkup
import app.egpt.android.phone.PhoneChecks
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Check now: the same findings a being gets from `checkup`, problems first, each with a button to the page that fixes it. */
@Composable
internal fun PhoneCheckupSection(vm: AppViewModel) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    var result by remember { mutableStateOf(PhoneCache.checkup) }
    var running by remember { mutableStateOf(false) }
    FoldSection(stringResource(R.string.phone_checkup), "phone_checkup", startOpen = true) {
        OutlinedButton(enabled = !running, onClick = {
            running = true
            scope.launch {
                val r = try { withContext(Dispatchers.IO) { Checkup.run(ctx, withCamera = true) } } catch (e: Exception) { null }
                if (r != null) { PhoneCache.checkup = r; result = r } else vm.info.value = ctx.getString(R.string.checkup_failed)
                running = false
            }
        }) { Text(stringResource(if (running) R.string.checkup_running else R.string.camera_check_now)) }
        val r = result
        if (r == null) {
            Text(stringResource(R.string.checkup_hint), style = MaterialTheme.typography.bodySmall)
        } else {
            val findings = PhoneChecks.findings(r.facts)
            Text(
                stringResource(R.string.checkup_counts, findings.count { it.level == PhoneChecks.Level.PROBLEM }, findings.count { it.level == PhoneChecks.Level.NOTICE }),
                style = MaterialTheme.typography.titleSmall
            )
            findings.forEach { f -> FindingRow(vm, f, r) }
            r.camera?.let { rep ->
                FoldSection(stringResource(R.string.camera_title), "phone_checkup_camera", sub = true) { CameraReportView(rep) }
            }
        }
    }
}

@Composable
private fun FindingRow(vm: AppViewModel, f: PhoneChecks.Finding, r: Checkup.Result) {
    val ctx = LocalContext.current
    val mark = when (f.level) { PhoneChecks.Level.PROBLEM -> "\u2716"; PhoneChecks.Level.NOTICE -> "\u25B2"; PhoneChecks.Level.OK -> "\u2714" }
    val color = when (f.level) {
        PhoneChecks.Level.PROBLEM -> MaterialTheme.colorScheme.error
        PhoneChecks.Level.NOTICE -> MaterialTheme.colorScheme.tertiary
        PhoneChecks.Level.OK -> MaterialTheme.colorScheme.onSurfaceVariant
    }
    val text = findingText(ctx, f, r)
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(mark, color = color)
        Column(Modifier.weight(1f)) { Text(text, style = MaterialTheme.typography.bodyMedium) }
        f.fix?.let { page ->
            OutlinedButton(onClick = { openSettingsPage(ctx, vm, page) }) { Text(stringResource(R.string.chk_fix)) }
        }
    }
}

/** The sentence in the app's language: the `chk_*` string of the finding's code; the camera one is the camera check's own wording. */
private fun findingText(ctx: android.content.Context, f: PhoneChecks.Finding, r: Checkup.Result): String {
    if (f.id == "camera" && r.facts.camera != null) return ctx.getString(verdictText(r.facts.camera))
    val id = ctx.resources.getIdentifier("chk_" + f.code.replace('.', '_'), "string", ctx.packageName)
    return if (id != 0) try { ctx.getString(id, *f.args.toTypedArray()) } catch (_: Exception) { f.text } else f.text
}

@Composable
internal fun SmallNote(text: String) = Text(text, style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(vertical = 2.dp))

package app.egpt.android.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Button
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import app.egpt.android.AppViewModel
import app.egpt.android.R
import app.egpt.android.phone.AppsInfo
import app.egpt.android.phone.AppsLogic
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** The installed apps, loaded off the main thread and listed lazily; a tap opens that app's own system page. */
@Composable
internal fun PhoneAppsSection(vm: AppViewModel, tick: Int) {
    val ctx = LocalContext.current
    var data by remember { mutableStateOf(PhoneCache.apps) }
    var sort by rememberSaveable { mutableStateOf("size") }
    var loading by remember { mutableStateOf(false) }
    FoldSection(stringResource(R.string.phone_apps), "phone_apps") {
        // Loaded when the section is opened (this block only runs then) and again on return from a Settings page.
        LaunchedEffect(tick) {
            loading = true
            val c = try { withContext(Dispatchers.IO) { AppsInfo.collect(ctx) } } catch (_: Exception) { null }
            if (c != null) { PhoneCache.apps = c; data = c }
            loading = false
        }
        val d = data
        if (d != null && !d.usageAccess) {
            SmallNote(stringResource(R.string.phone_apps_no_usage))
            OutlinedButton(onClick = { openSettingsPage(ctx, vm, "usage_access") }) { Text(stringResource(R.string.grant_access)) }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            listOf("size" to R.string.apps_sort_size, "unused" to R.string.apps_sort_unused, "used" to R.string.apps_sort_used).forEach { (k, label) ->
                if (sort == k) Button(onClick = {}) { Text(stringResource(label)) } else OutlinedButton(onClick = { sort = k }) { Text(stringResource(label)) }
            }
        }
        if (d == null) Text(stringResource(if (loading) R.string.checkup_running else R.string.nothing_yet), style = MaterialTheme.typography.bodySmall)
        else {
            val list = remember(d, sort) { AppsLogic.order(d.apps.filter { it.pkg != ctx.packageName }, sort) }
            LazyColumn(Modifier.fillMaxWidth().heightIn(max = 420.dp)) {
                items(list, key = { it.pkg }) { a -> AppLine(a, vm) }
            }
        }
    }
}

@Composable
private fun AppLine(a: AppsLogic.App, vm: AppViewModel) {
    val ctx = LocalContext.current
    val now = System.currentTimeMillis()
    val size = a.sizeBytes?.let { stringResource(if (a.sizeIsApkOnly) R.string.app_size_apk else R.string.app_size, (it + 524_288) / 1_048_576) } ?: "?"
    val last = a.lastUsed?.let { if (it <= 0) stringResource(R.string.app_never_used) else stringResource(R.string.app_used_days, ((now - it) / 86_400_000L).coerceAtLeast(0)) }
    val screen = a.screenMs7d?.let { stringResource(R.string.app_screen_min, it / 60_000) }
    val flags = (a.permissions + a.roles).sorted().joinToString(", ")
    Column(Modifier.fillMaxWidth().clickable { openSettingsPage(ctx, vm, "app_permissions", a.pkg) }.padding(vertical = 6.dp)) {
        Text(a.label, maxLines = 1, style = MaterialTheme.typography.bodyLarge)
        Text(listOfNotNull(size, last, screen).joinToString(" · "), style = MaterialTheme.typography.bodySmall)
        if (flags.isNotEmpty()) Text(flags, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
    HorizontalDivider()
}

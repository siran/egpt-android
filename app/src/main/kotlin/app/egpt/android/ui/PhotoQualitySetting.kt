package app.egpt.android.ui

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.selection.selectable
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import app.egpt.android.R

/** Settings, Photos: how a photo from the gallery or the camera is sent. The chat page asks at each send. */
@Composable
fun PhotoQualitySetting() {
    val ctx = LocalContext.current
    var quality by remember { mutableStateOf(UiPrefs.photoQuality(ctx)) }
    Column {
        Text(stringResource(R.string.photo_quality), style = MaterialTheme.typography.titleSmall)
        listOf(
            "standard" to R.string.photo_quality_standard,
            "hd" to R.string.photo_quality_hd,
            "original" to R.string.photo_quality_original
        ).forEach { (value, label) ->
            val pick = {
                quality = value
                UiPrefs.setPhotoQuality(ctx, value)
            }
            Row(
                Modifier.fillMaxWidth().heightIn(min = 56.dp).selectable(selected = quality == value, role = Role.RadioButton, onClick = pick),
                verticalAlignment = Alignment.CenterVertically
            ) {
                RadioButton(selected = quality == value, onClick = null)
                Text(stringResource(label), Modifier.padding(start = 12.dp))
            }
        }
    }
}

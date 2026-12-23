package app.egpt.android.ui

import android.content.Context
import app.egpt.android.R
import app.egpt.android.phone.AppsInfo
import app.egpt.android.phone.Checkup
import app.egpt.android.phone.PhoneOpen

/** What the Phone screen last found, kept across rotation (the screen's own state is rebuilt then). */
internal object PhoneCache {
    @Volatile var checkup: Checkup.Result? = null
    @Volatile var apps: AppsInfo.Collected? = null
}

/** Opens a settings page of [PhoneOpen] from the user's own screen (the app is in front, so Android allows it). */
internal fun openSettingsPage(ctx: Context, vm: app.egpt.android.AppViewModel, id: String, pkg: String? = null) {
    if (!PhoneOpen.startNow(ctx, PhoneOpen.intents(ctx, id, pkg))) vm.info.value = ctx.getString(R.string.phone_no_page)
}

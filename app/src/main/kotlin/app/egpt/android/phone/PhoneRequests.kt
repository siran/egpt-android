package app.egpt.android.phone

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.location.Location
import android.location.LocationManager
import android.os.BatteryManager
import androidx.core.content.ContextCompat
import androidx.core.location.LocationManagerCompat
import androidx.core.os.CancellationSignal
import androidx.core.util.Consumer
import app.egpt.android.data.Pairing
import app.egpt.android.net.NodeApi
import app.egpt.android.net.describeError
import app.egpt.android.notify.NotifyState
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONArray
import org.json.JSONObject
import kotlin.coroutines.resume

/** Answers `phone_request` events from the node. A capability whose switch is off is refused. */
object PhoneRequests {
    private const val DISABLED = "disabled on the phone"

    suspend fun handle(ctx: Context, node: Pairing, req: JSONObject) {
        val id = req.optString("id")
        val cap = req.optString("cap")
        if (id.isBlank()) return
        val name = node.nodeName.ifBlank { "node" }
        val api = NodeApi(node.url, node.token)
        var ok = false
        var data: JSONObject? = null
        var error: String? = null
        try {
            when (cap) {
                "battery" -> if (!PhonePrefs.battery(ctx)) error = DISABLED else { data = battery(ctx); ok = true }
                "location" -> if (!PhonePrefs.location(ctx)) error = DISABLED else { data = location(ctx); ok = true }
                "camera" -> if (!PhonePrefs.camera(ctx)) error = DISABLED else {
                    data = withContext(Dispatchers.IO) { CameraCheck.json(CameraCheck.run(ctx)) }
                    ok = true
                }
                "ping" -> {
                    data = JSONObject().put("app_version", versionName(ctx)).put("caps_enabled", JSONArray(PhonePrefs.enabledCaps(ctx)))
                    ok = true
                }
                else -> error = "unknown capability: $cap"
            }
        } catch (e: Exception) {
            error = describeError(e)
        }
        PhoneLog.add(ctx, cap.ifBlank { "?" }, ok, if (ok) "answered" else error.orEmpty(), name)
        try {
            api.postPhoneResult(id, ok, data, error)
        } catch (e: Exception) {
            PhoneLog.add(ctx, cap.ifBlank { "?" }, false, "could not send the answer: ${describeError(e)}", name)
        }
    }

    private fun versionName(ctx: Context) = try { ctx.packageManager.getPackageInfo(ctx.packageName, 0).versionName.orEmpty() } catch (_: Exception) { "" }

    private fun battery(ctx: Context): JSONObject {
        val i = ctx.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED)) ?: throw IllegalStateException("battery state unavailable")
        val level = i.getIntExtra(BatteryManager.EXTRA_LEVEL, -1)
        val scale = i.getIntExtra(BatteryManager.EXTRA_SCALE, 100)
        val status = i.getIntExtra(BatteryManager.EXTRA_STATUS, -1)
        val charging = status == BatteryManager.BATTERY_STATUS_CHARGING || status == BatteryManager.BATTERY_STATUS_FULL
        return JSONObject().put("level", if (level >= 0) level * 100 / scale else -1).put("charging", charging)
    }

    private fun granted(ctx: Context, p: String) = ContextCompat.checkSelfPermission(ctx, p) == PackageManager.PERMISSION_GRANTED

    /**
     * One-shot location from the system providers (no Google services). With the app in the background this
     * needs "Allow all the time", so the Phone screen asks for that; a location-type foreground service is not used.
     */
    @SuppressLint("MissingPermission")
    private suspend fun location(ctx: Context): JSONObject {
        val fine = granted(ctx, Manifest.permission.ACCESS_FINE_LOCATION)
        val coarse = granted(ctx, Manifest.permission.ACCESS_COARSE_LOCATION)
        if (!fine && !coarse) throw IllegalStateException("location permission not granted on the phone")
        if (!NotifyState.foreground && !granted(ctx, Manifest.permission.ACCESS_BACKGROUND_LOCATION)) {
            throw IllegalStateException("location needs \"Allow all the time\" while the app is closed")
        }
        val lm = ctx.getSystemService(LocationManager::class.java)
        val providers = listOf(LocationManager.GPS_PROVIDER, LocationManager.NETWORK_PROVIDER)
            .filter { lm.isProviderEnabled(it) && (fine || it == LocationManager.NETWORK_PROVIDER) }
        if (providers.isEmpty()) throw IllegalStateException("location is switched off on the phone")
        var loc: Location? = null
        for (p in providers) {
            loc = withTimeoutOrNull(20_000) { current(ctx, lm, p) }
            if (loc != null) break
        }
        if (loc == null) loc = providers.firstNotNullOfOrNull { lm.getLastKnownLocation(it) }
        if (loc == null) throw IllegalStateException("no location fix")
        return JSONObject().put("lat", loc.latitude).put("lon", loc.longitude).put("accuracy_m", loc.accuracy.toDouble()).put("ts", loc.time)
    }

    @SuppressLint("MissingPermission")
    private suspend fun current(ctx: Context, lm: LocationManager, provider: String): Location? =
        suspendCancellableCoroutine { cont ->
            val signal = CancellationSignal()
            cont.invokeOnCancellation { signal.cancel() }
            LocationManagerCompat.getCurrentLocation(lm, provider, signal, ContextCompat.getMainExecutor(ctx), Consumer { l ->
                if (cont.isActive) cont.resume(l)
            })
        }
}

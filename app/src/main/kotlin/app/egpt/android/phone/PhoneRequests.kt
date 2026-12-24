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
        var outcome: Outcome? = null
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
                else -> if (cap in MANAGED) {
                    val o = withContext(Dispatchers.IO) { managed(ctx, node, name, cap, PhoneJson.toMap(req.optJSONObject("args")), req.optInt("max_result", 0)) }
                    outcome = o
                    ok = o.ok
                    error = o.error
                    if (o.ok && o.data != null) {
                        // A picture may use what the node says it accepts (max_result); an older node says nothing, and keeps 64 KiB.
                        val limit = if (o.data.containsKey("image") && req.optInt("max_result", 0) > RESULT_MAX) req.optInt("max_result") - ScreenPicture.ENVELOPE else RESULT_MAX
                        if (JsonText.bytes(o.data) > limit) { ok = false; error = "the answer is too large for the result path (limit ${limit / 1024} KiB)" }
                        else data = PhoneJson.toJson(o.data)
                    }
                } else error = "unknown capability: $cap"
            }
        } catch (e: Exception) {
            error = describeError(e)
        }
        val logOk = ok && outcome?.logFailed != true
        PhoneLog.add(ctx, cap.ifBlank { "?" }, logOk, outcome?.log ?: if (ok) "answered" else error.orEmpty(), name)
        try {
            api.postPhoneResult(id, ok, data, error)
        } catch (e: Exception) {
            PhoneLog.add(ctx, cap.ifBlank { "?" }, false, "could not send the answer: ${describeError(e)}", name)
        }
        outcome?.notice?.let { try { PhoneNotices.changed(ctx, name, it) } catch (_: Exception) {} }
        try { outcome?.after?.invoke() } catch (e: Exception) { PhoneLog.add(ctx, cap, false, "${describeError(e)}", name) }
    }

    /** The node's result body is limited to 64 KiB; an answer stays under this. */
    private const val RESULT_MAX = 60_000

    private val MANAGED = setOf("checkup", "apps", "settings", "set", "ring", "open", "alarm", "screen", "act")

    /** The capabilities of the phone manager. Each has its own switch; only an operator node may ask. */
    private suspend fun managed(ctx: Context, node: Pairing, name: String, cap: String, args: Map<String, Any?>, maxResult: Int): Outcome {
        if (!PhoneNode.isOperator(node)) return Outcome.err("only an operator node may ask the phone")
        return when (cap) {
            "checkup", "apps", "settings" -> when {
                !PhonePrefs.diagnostics(ctx) -> Outcome.err(DISABLED)
                cap == "checkup" -> {
                    val r = Checkup.run(ctx, withCamera = PhonePrefs.camera(ctx))
                    Outcome.ok(Checkup.json(r, cameraSwitchOff = !PhonePrefs.camera(ctx)))
                }
                cap == "apps" -> AppsInfo.answer(ctx, args).let { (d, e) -> if (d != null) Outcome.ok(d) else Outcome.err(e.orEmpty()) }
                else -> Outcome.ok(PhoneSettings.describeAll(ctx))
            }
            "set", "ring", "open", "alarm" -> when {
                !PhonePrefs.changes(ctx) -> Outcome.err(DISABLED)
                cap == "set" -> PhoneSettings.set(ctx, name, args)
                cap == "ring" -> {
                    val (secs, err) = PhoneControls.ringSeconds(args)
                    if (secs == null) Outcome.err(err.orEmpty()) else Ring.start(ctx, name, secs)
                }
                cap == "open" -> PhoneOpen.open(ctx, name, args)
                else -> PhoneOpen.alarm(ctx, name, args)
            }
            else -> when {
                !PhonePrefs.control(ctx) -> Outcome.err(DISABLED)
                cap == "screen" -> ScreenControl.screen(ctx, name, args, maxResult)
                else -> ScreenControl.act(ctx, name, args)
            }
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

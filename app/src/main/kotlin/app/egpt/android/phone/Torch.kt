package app.egpt.android.phone

import android.content.Context
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraManager
import android.os.Handler
import android.os.Looper
import kotlinx.coroutines.delay
import java.util.concurrent.ConcurrentHashMap

/** The flashlight, through CameraManager (no camera permission). Its state is what the system reports back, not what was asked. */
object Torch {
    private val state = ConcurrentHashMap<String, Boolean>()
    @Volatile private var registered = false

    private fun manager(ctx: Context) = ctx.applicationContext.getSystemService(CameraManager::class.java)

    @Synchronized
    private fun register(ctx: Context) {
        if (registered) return
        registered = true
        manager(ctx).registerTorchCallback(object : CameraManager.TorchCallback() {
            override fun onTorchModeChanged(cameraId: String, enabled: Boolean) { state[cameraId] = enabled }
            override fun onTorchModeUnavailable(cameraId: String) { state.remove(cameraId) }
        }, Handler(Looper.getMainLooper()))
    }

    /** The back camera with a flash, else any camera with one. */
    fun cameraId(ctx: Context): String? {
        val m = manager(ctx)
        val withFlash = m.cameraIdList.filter { m.getCameraCharacteristics(it).get(CameraCharacteristics.FLASH_INFO_AVAILABLE) == true }
        return withFlash.firstOrNull { m.getCameraCharacteristics(it).get(CameraCharacteristics.LENS_FACING) == CameraCharacteristics.LENS_FACING_BACK }
            ?: withFlash.firstOrNull()
    }

    suspend fun read(ctx: Context): Boolean? {
        val id = try { cameraId(ctx) } catch (_: Exception) { null } ?: return null
        register(ctx)
        repeat(10) { if (state.containsKey(id)) return state[id]; delay(100) }
        return state[id]
    }

    /** Asks for [on] and waits up to 1.5 s for the system to say so; the state it then reports, or null when unknown. */
    suspend fun set(ctx: Context, on: Boolean): Pair<Boolean?, String?> {
        val id = try { cameraId(ctx) } catch (_: Exception) { null } ?: return null to "this phone has no flashlight"
        register(ctx)
        try {
            manager(ctx).setTorchMode(id, on)
        } catch (e: Exception) {
            return state[id] to "Android refused the flashlight: ${e.message}"
        }
        repeat(15) { if (state[id] == on) return on to null; delay(100) }
        return state[id] to null
    }
}

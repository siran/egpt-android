package app.egpt.android.phone

import android.accessibilityservice.AccessibilityService
import android.view.accessibility.AccessibilityEvent

/**
 * The accessibility service of the phone manager. It does nothing by itself: it reads or operates the screen only while
 * [ScreenControl] runs a request that came from a chat with "Full control from the chat" on. Its one event type, a window
 * change, only keeps the name of the app in front.
 */
class ScreenService : AccessibilityService() {
    override fun onServiceConnected() {
        super.onServiceConnected()
        instance = this
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        val p = event?.packageName?.toString()
        if (!p.isNullOrEmpty()) lastPackage = p
    }

    override fun onInterrupt() {}

    override fun onUnbind(intent: android.content.Intent?): Boolean {
        if (instance === this) instance = null
        return super.onUnbind(intent)
    }

    override fun onDestroy() {
        if (instance === this) instance = null
        super.onDestroy()
    }

    companion object {
        @Volatile var instance: ScreenService? = null
        @Volatile var lastPackage: String? = null
        val connected: Boolean get() = instance != null
    }
}

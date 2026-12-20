package app.egpt.android.ui

import android.app.LocaleManager
import android.content.Context
import android.content.res.Configuration
import android.content.res.Resources
import android.os.Build
import android.os.LocaleList
import androidx.annotation.StringRes
import java.util.Locale

/**
 * The language of the app, Spanish or English. The choice lives in [UiPrefs] ("" = follow the phone, "es", "en");
 * [resolve] turns it into the language in use; the page asks for the same answer through egptNative.lang().
 */
object Lang {
    /** The language in use: an explicit choice wins, else Spanish if the phone is Spanish, else English (the default). */
    fun resolve(choice: String, phoneLanguage: String): String = when (choice) {
        "es", "en" -> choice
        else -> if (phoneLanguage.lowercase(Locale.ROOT).startsWith("es")) "es" else "en"
    }

    /** The phone's own language, never the app's override. */
    private fun phoneLanguage(): String = Resources.getSystem().configuration.locales.get(0)?.language.orEmpty()

    /** "es" or "en": what the app and its pages show now. */
    fun current(c: Context): String = resolve(UiPrefs.language(c), phoneLanguage())

    /** [base] with the chosen language; unchanged while the choice is Automatic (the system's own handling then applies). */
    fun wrap(base: Context): Context {
        val choice = UiPrefs.language(base)
        if (choice.isEmpty()) return base
        val locale = Locale(choice)
        Locale.setDefault(locale)
        val cfg = Configuration(base.resources.configuration)
        cfg.setLocale(locale)
        return base.createConfigurationContext(cfg)
    }

    /** A string for code with no Compose, in the language in use (services, receivers, the ViewModel). */
    fun str(c: Context, @StringRes id: Int, vararg args: Any): String = wrap(c).getString(id, *args)

    /**
     * Stores the choice ("" Automatic, "es", "en") and, on Android 13+, hands it to the system's per-app language so
     * Settings > Apps > eGPT > Language shows it. The caller reloads the screens: Android 13+ restarts the activities by
     * itself; before that, [needsRecreate] says the activity must be recreated.
     */
    fun set(c: Context, choice: String) {
        UiPrefs.setLanguage(c, choice)
        if (Build.VERSION.SDK_INT >= 33) {
            c.getSystemService(LocaleManager::class.java).applicationLocales =
                if (choice.isEmpty()) LocaleList.getEmptyLocaleList() else LocaleList.forLanguageTags(choice)
        }
    }

    val needsRecreate: Boolean get() = Build.VERSION.SDK_INT < 33

    /**
     * Android 13+: the user may also change the language in the system's per-app settings. Takes that into the stored
     * choice; true when it differed (the pages then load again).
     */
    fun syncFromSystem(c: Context): Boolean {
        if (Build.VERSION.SDK_INT < 33) return false
        val locales = c.getSystemService(LocaleManager::class.java).applicationLocales
        val tag = if (locales.isEmpty) "" else locales.get(0).language.takeIf { it == "es" || it == "en" } ?: ""
        if (tag == UiPrefs.language(c)) return false
        UiPrefs.setLanguage(c, tag)
        return true
    }
}

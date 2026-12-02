package app.egpt.android.data

import android.content.Context
import android.content.pm.PackageInfo
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.content.pm.PackageInfoCompat
import java.io.File
import java.security.MessageDigest

/** Native check of a downloaded update APK: same package, same signing certificate, higher versionCode. */
object ApkVerify {
    private val flags: Int
        get() = if (Build.VERSION.SDK_INT >= 28) PackageManager.GET_SIGNING_CERTIFICATES else @Suppress("DEPRECATION") PackageManager.GET_SIGNATURES

    /** Returns null when the APK may be installed, otherwise the reason it is refused. */
    fun check(ctx: Context, apk: File): String? {
        val pm = ctx.packageManager
        val candidate = try { pm.getPackageArchiveInfo(apk.path, flags) } catch (e: Exception) { null }
            ?: return "the file is not a readable APK"
        if (candidate.packageName != ctx.packageName) {
            return "its package is ${candidate.packageName}, not ${ctx.packageName}"
        }
        val installed = pm.getPackageInfo(ctx.packageName, flags)
        val newCode = PackageInfoCompat.getLongVersionCode(candidate)
        val oldCode = PackageInfoCompat.getLongVersionCode(installed)
        if (newCode <= oldCode) return "its versionCode $newCode is not higher than the installed $oldCode"
        val a = signers(candidate)
        val b = signers(installed)
        if (a.isNullOrEmpty()) return "its signing certificate cannot be read"
        if (b.isNullOrEmpty() || a != b) return "its signing certificate differs from the installed app"
        return null
    }

    @Suppress("DEPRECATION")
    private fun signers(info: PackageInfo): Set<String>? {
        val sigs = if (Build.VERSION.SDK_INT >= 28) info.signingInfo?.apkContentsSigners else info.signatures
        return sigs?.map { s -> MessageDigest.getInstance("SHA-256").digest(s.toByteArray()).joinToString("") { "%02x".format(it) } }?.toSet()
    }
}

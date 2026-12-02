package app.egpt.android.data

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/** AES-GCM with a non-exportable Android Keystore key. */
private object KeystoreCrypto {
    private const val ALIAS = "egpt-token-key"

    private fun key(): SecretKey {
        val ks = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        (ks.getKey(ALIAS, null) as? SecretKey)?.let { return it }
        val gen = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore")
        gen.init(
            KeyGenParameterSpec.Builder(ALIAS, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setKeySize(256)
                .build()
        )
        return gen.generateKey()
    }

    fun encrypt(plain: String): String {
        val c = Cipher.getInstance("AES/GCM/NoPadding")
        c.init(Cipher.ENCRYPT_MODE, key())
        val ct = c.doFinal(plain.toByteArray())
        return Base64.encodeToString(c.iv, Base64.NO_WRAP) + ":" + Base64.encodeToString(ct, Base64.NO_WRAP)
    }

    fun decrypt(blob: String): String? = try {
        val (iv, ct) = blob.split(":")
        val c = Cipher.getInstance("AES/GCM/NoPadding")
        c.init(Cipher.DECRYPT_MODE, key(), GCMParameterSpec(128, Base64.decode(iv, Base64.NO_WRAP)))
        String(c.doFinal(Base64.decode(ct, Base64.NO_WRAP)))
    } catch (e: Exception) {
        null
    }
}

data class Pairing(
    val url: String,
    val token: String,
    val nodeName: String,
    val nodeVersion: String,
    val device: String
)

/** The one paired node; the token is stored only in encrypted form. */
class PairingStore(context: Context) {
    private val prefs = context.getSharedPreferences("pairing", Context.MODE_PRIVATE)

    fun load(): Pairing? {
        val url = prefs.getString("url", null) ?: return null
        val blob = prefs.getString("token", null) ?: return null
        val token = KeystoreCrypto.decrypt(blob) ?: return null
        return Pairing(
            url, token,
            prefs.getString("node", "") ?: "",
            prefs.getString("version", "") ?: "",
            prefs.getString("device", "") ?: ""
        )
    }

    fun save(p: Pairing) {
        prefs.edit()
            .putString("url", p.url)
            .putString("token", KeystoreCrypto.encrypt(p.token))
            .putString("node", p.nodeName)
            .putString("version", p.nodeVersion)
            .putString("device", p.device)
            .apply()
    }

    fun clear() = prefs.edit().clear().apply()
}

package app.egpt.android.data

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import org.json.JSONArray
import org.json.JSONObject
import java.security.KeyStore
import java.util.UUID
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
    val device: String,
    val role: String = "",
    val home: Boolean = false,
    val notify: Boolean = true,
    val id: String = UUID.randomUUID().toString(),
    val you: String = ""
) {
    /** A guest node never offers doors, notes sync, work views or updates. */
    val guest: Boolean get() = role.equals("guest", ignoreCase = true)
}

/** The paired nodes (one is home). Tokens are stored only in encrypted form. */
class PairingStore(context: Context) {
    private val prefs = context.getSharedPreferences("pairing", Context.MODE_PRIVATE)

    init { migrate() }

    /** The old single pairing becomes the home node. */
    @Synchronized
    private fun migrate() {
        if (prefs.contains("nodes")) return
        val url = prefs.getString("url", null)
        val blob = prefs.getString("token", null)
        val arr = JSONArray()
        if (url != null && blob != null) {
            arr.put(
                JSONObject().put("id", UUID.randomUUID().toString()).put("url", url).put("token", blob)
                    .put("node", prefs.getString("node", "")).put("version", prefs.getString("version", ""))
                    .put("device", prefs.getString("device", "")).put("role", "").put("home", true).put("notify", true)
            )
        }
        prefs.edit().clear().putString("nodes", arr.toString()).apply()
    }

    @Synchronized
    fun all(): List<Pairing> {
        val arr = try { JSONArray(prefs.getString("nodes", "[]")) } catch (e: Exception) { JSONArray() }
        return (0 until arr.length()).mapNotNull {
            val o = arr.getJSONObject(it)
            val token = KeystoreCrypto.decrypt(o.optString("token")) ?: return@mapNotNull null
            Pairing(
                o.optString("url"), token, o.optString("node"), o.optString("version"), o.optString("device"),
                o.optString("role"), o.optBoolean("home"), o.optBoolean("notify", true), o.optString("id"), o.optString("you")
            )
        }
    }

    fun get(id: String): Pairing? = all().firstOrNull { it.id == id }
    fun home(): Pairing? = all().let { l -> l.firstOrNull { it.home } ?: l.firstOrNull() }

    /** The home node (kept for callers that only need one). */
    fun load(): Pairing? = home()

    @Synchronized
    private fun write(list: List<Pairing>) {
        val arr = JSONArray()
        list.forEach {
            arr.put(
                JSONObject().put("id", it.id).put("url", it.url).put("token", KeystoreCrypto.encrypt(it.token))
                    .put("node", it.nodeName).put("version", it.nodeVersion).put("device", it.device)
                    .put("role", it.role).put("home", it.home).put("notify", it.notify).put("you", it.you)
            )
        }
        prefs.edit().putString("nodes", arr.toString()).apply()
    }

    /** Insert or replace by id; the first node added becomes home. */
    @Synchronized
    fun save(p: Pairing) {
        val list = all().toMutableList()
        val idx = list.indexOfFirst { it.id == p.id }
        val node = if (list.isEmpty()) p.copy(home = true) else p
        if (idx >= 0) list[idx] = node else list.add(node)
        write(list)
    }

    @Synchronized
    fun remove(id: String) {
        val list = all().filter { it.id != id }.toMutableList()
        if (list.isNotEmpty() && list.none { it.home }) list[0] = list[0].copy(home = true)
        write(list)
    }

    @Synchronized
    fun setHome(id: String) = write(all().map { it.copy(home = it.id == id) })

    @Synchronized
    fun setNotify(id: String, on: Boolean) = write(all().map { if (it.id == id) it.copy(notify = on) else it })

    fun clear() = prefs.edit().clear().putString("nodes", "[]").apply()
}

package app.egpt.android.phone

import org.json.JSONArray
import org.json.JSONObject

/** Between org.json (the wire) and the plain maps and lists the pure logic works with. */
object PhoneJson {
    fun toMap(o: JSONObject?): Map<String, Any?> {
        if (o == null) return emptyMap()
        val out = LinkedHashMap<String, Any?>()
        for (k in o.keys()) out[k] = plain(o.get(k))
        return out
    }

    private fun plain(v: Any?): Any? = when (v) {
        null, JSONObject.NULL -> null
        is JSONObject -> toMap(v)
        is JSONArray -> (0 until v.length()).map { plain(v.get(it)) }
        else -> v
    }

    fun toJson(m: Map<String, Any?>): JSONObject = JSONObject(JsonText.write(m))
}

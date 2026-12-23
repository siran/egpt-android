package app.egpt.android.phone

import org.junit.Assert.assertEquals
import org.junit.Test

class JsonTextTest {
    @Test fun scalarsMapsAndLists() {
        assertEquals("""{"a":1,"b":[true,null,"x"],"c":{"d":2.5}}""", JsonText.write(linkedMapOf("a" to 1, "b" to listOf(true, null, "x"), "c" to mapOf("d" to 2.5))))
        assertEquals("[]", JsonText.write(emptyList<Int>()))
        assertEquals("null", JsonText.write(Double.NaN))
    }

    @Test fun textIsEscaped() {
        assertEquals("\"a\\\"b\\\\c\\n\\u0001\"", JsonText.write("a\"b\\c\n\u0001"))
    }

    @Test fun bytesCountUtf8() {
        assertEquals("\"é\"".toByteArray(Charsets.UTF_8).size, JsonText.bytes("é"))
    }
}

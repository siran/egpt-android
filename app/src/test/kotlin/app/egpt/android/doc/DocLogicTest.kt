package app.egpt.android.doc

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class DocLogicTest {
    private fun bytes(vararg v: Int) = ByteArray(v.size) { v[it].toByte() }

    private fun roundTrip(b: ByteArray): Decoded {
        val d = DocLogic.decode(b)!!
        assertArrayEquals(b, DocLogic.encode(d.text, d.format))
        return d
    }

    @Test fun utf8WithAndWithoutItsMark() {
        val plain = "café \uD83D\uDE00\nsecond\n".toByteArray()
        assertEquals(TextFormat(Enc.Utf8, false, Eol.Lf), roundTrip(plain).format)
        val marked = bytes(0xEF, 0xBB, 0xBF) + plain
        val d = roundTrip(marked)
        assertEquals(TextFormat(Enc.Utf8, true, Eol.Lf), d.format)
        assertEquals("café \uD83D\uDE00\nsecond\n", d.text)
    }

    @Test fun utf16BothWays() {
        val text = "año\r\ndos\r\n"
        for ((mark, enc) in listOf(bytes(0xFF, 0xFE) to Enc.Utf16Le, bytes(0xFE, 0xFF) to Enc.Utf16Be)) {
            val d = roundTrip(mark + text.toByteArray(if (enc == Enc.Utf16Le) Charsets.UTF_16LE else Charsets.UTF_16BE))
            assertEquals(TextFormat(enc, true, Eol.CrLf), d.format)
            assertEquals("año\ndos\n", d.text)
        }
    }

    @Test fun otherBytesAreWindows1252AndEveryOneComesBack() {
        val d = roundTrip(bytes(0x93, 0x63, 0x61, 0x66, 0xE9, 0x94, 0x80, 0x81, 0x8D, 0x8F, 0x90, 0x9D))
        assertEquals(Enc.Cp1252, d.format.enc)
        assertEquals("\u201Ccafé\u201D\u20AC\u0081\u008D\u008F\u0090\u009D", d.text)
        assertNull(DocLogic.encode("\u2603", d.format))
    }

    @Test fun lineEndingsAreKept() {
        assertEquals(Eol.Cr, roundTrip("a\rb\r".toByteArray()).format.eol)
        val mixed = roundTrip("a\r\nb\nc\r".toByteArray())
        assertEquals(Eol.Mixed, mixed.format.eol)
        assertEquals("a\r\nb\nc\r", mixed.text)
        val dos = TextFormat(eol = Eol.CrLf)
        assertEquals("a\r\nb\r\n", String(DocLogic.encode("a\nb\n", dos)!!))
    }

    @Test fun whatIsNotTextIsRefused() {
        assertNull(DocLogic.decode(bytes(0x89, 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A, 0, 0, 0, 13)))
        assertNull(DocLogic.decode(bytes(1, 2, 3, 4, 5)))
        assertNull(DocLogic.decode(bytes(0xFF, 0xFE, 0x61)))
        assertEquals("\u001B[31mred\u001B[0m", DocLogic.decode("\u001B[31mred\u001B[0m".toByteArray())!!.text)
        assertEquals("", DocLogic.decode(ByteArray(0))!!.text)
    }

    @Test fun aCutFileEndsOnAWholeCharacter() {
        val whole = "aé\uD83D\uDE00".toByteArray()
        assertEquals("aé", DocLogic.decode(whole.copyOf(whole.size - 1), cut = true)!!.text)
        assertEquals(Enc.Utf8, DocLogic.decode(whole.copyOf(2), cut = true)!!.format.enc)
        val wide = bytes(0xFF, 0xFE) + "a\uD83D\uDE00".toByteArray(Charsets.UTF_16LE)
        assertEquals("a", DocLogic.decode(wide.copyOf(wide.size - 1), cut = true)!!.text)
    }

    @Test fun kinds() {
        assertEquals(DocKind.Markdown, DocLogic.kind("text/plain", "read.MD"))
        assertEquals(DocKind.Markdown, DocLogic.kind("text/markdown", "x"))
        assertEquals(DocKind.Html, DocLogic.kind("text/html; charset=utf-8", "x"))
        assertEquals(DocKind.Html, DocLogic.kind("application/octet-stream", "page.htm"))
        for (mime in listOf("application/json", "text/xml", "text/comma-separated-values", "application/x-yaml", "text/x-python"))
            assertEquals(mime, DocKind.Code, DocLogic.kind(mime, "x"))
        assertEquals(DocKind.Code, DocLogic.kind("text/plain", "server.log"))
        assertEquals(DocKind.Plain, DocLogic.kind("text/plain", "letter.txt"))
        assertEquals(DocKind.Plain, DocLogic.kind(null, "film.srt"))
    }

    @Test fun onlyWebMailAndPhoneLinksOpen() {
        for (url in listOf("https://example.org", "HTTP://example.org", "mailto:a@example.org", "tel:000")) assertTrue(url, DocLogic.opensOutside(url))
        for (url in listOf("file:///sdcard/x", "content://x/y", "intent://x#Intent;end", "javascript:alert(1)", "page.html", "egpt://x"))
            assertFalse(url, DocLogic.opensOutside(url))
    }

    @Test fun onlyOtherAppsContentAndItsOwnDownloads() {
        val own = "app.egpt.android.files"
        fun ok(scheme: String?, authority: String?, vararg path: String) = DocLogic.allowed(scheme, authority, path.toList(), own)
        assertTrue(ok("content", "docs.example", "a"))
        assertFalse(ok("file", null, "data", "data", "app.egpt.android", "files", "x"))
        assertFalse(ok("http", "example.org", "x"))
        assertTrue(ok("content", own, "downloads", "notes.txt"))
        assertFalse(ok("content", own, "camera", "x"))
        assertFalse(ok("content", "0@$own", "updates", "x"))
        assertFalse(ok("content", own, "downloads", "..", "x"))
    }

    @Test fun blocksBreakAtLineEnds() {
        val text = (1..50).joinToString("\n") { "line $it" }
        val blocks = DocLogic.blocks(text, 40)
        assertEquals(text, blocks.joinToString("\n"))
        assertTrue(blocks.all { it.length <= 40 })
        val long = "x".repeat(99) + "\uD83D\uDE00" + "y".repeat(20)
        val cut = DocLogic.blocks(long, 100)
        assertEquals(long, cut.joinToString(""))
        assertEquals(99, cut[0].length)
    }
}

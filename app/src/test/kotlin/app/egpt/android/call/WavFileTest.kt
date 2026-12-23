package app.egpt.android.call

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Test

class WavFileTest {
    private fun le(b: ByteArray, at: Int) = (0 until 4).sumOf { (b[at + it].toInt() and 0xFF) shl (8 * it) }

    @Test fun headerDescribes16BitMonoPcm() {
        val h = WavFile.header(640)
        assertEquals(44, h.size)
        assertEquals("RIFF", String(h, 0, 4))
        assertEquals("WAVE", String(h, 8, 4))
        assertEquals("fmt ", String(h, 12, 4))
        assertEquals("data", String(h, 36, 4))
        assertEquals(36 + 640, le(h, 4))
        assertEquals(16000, le(h, 24))
        assertEquals(32000, le(h, 28))
        assertEquals(640, le(h, 40))
        assertEquals(1, h[20].toInt())
        assertEquals(1, h[22].toInt())
        assertEquals(16, h[34].toInt())
    }

    @Test fun theFileHoldsTheSamplesLittleEndian() {
        val f = File.createTempFile("call", ".wav")
        try {
            WavFile.write(f, shortArrayOf(1, -2, 0x1234))
            val b = f.readBytes()
            assertEquals(44 + 6, b.size)
            assertEquals(6, le(b, 40))
            assertEquals(1, b[44].toInt()); assertEquals(0, b[45].toInt())
            assertEquals(0xFE, b[46].toInt() and 0xFF); assertEquals(0xFF, b[47].toInt() and 0xFF)
            assertEquals(0x34, b[48].toInt()); assertEquals(0x12, b[49].toInt())
        } finally { f.delete() }
    }
}

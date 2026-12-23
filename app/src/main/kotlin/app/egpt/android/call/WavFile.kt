package app.egpt.android.call

import java.io.File

/** 16-bit mono PCM as a WAV file: whisper's own input format, so nothing is lost, and no codec can fail on a phone. */
object WavFile {
    const val SAMPLE_RATE = 16000

    fun header(dataBytes: Int, sampleRate: Int = SAMPLE_RATE): ByteArray {
        val b = ByteArray(44)
        fun str(at: Int, s: String) { for (i in s.indices) b[at + i] = s[i].code.toByte() }
        fun int(at: Int, v: Int) { for (i in 0 until 4) b[at + i] = ((v shr (8 * i)) and 0xFF).toByte() }
        fun short(at: Int, v: Int) { b[at] = (v and 0xFF).toByte(); b[at + 1] = ((v shr 8) and 0xFF).toByte() }
        str(0, "RIFF"); int(4, 36 + dataBytes); str(8, "WAVE")
        str(12, "fmt "); int(16, 16); short(20, 1); short(22, 1); int(24, sampleRate); int(28, sampleRate * 2); short(32, 2); short(34, 16)
        str(36, "data"); int(40, dataBytes)
        return b
    }

    fun write(file: File, pcm: ShortArray, count: Int = pcm.size, sampleRate: Int = SAMPLE_RATE) {
        val bytes = ByteArray(count * 2)
        for (i in 0 until count) {
            bytes[2 * i] = (pcm[i].toInt() and 0xFF).toByte()
            bytes[2 * i + 1] = ((pcm[i].toInt() shr 8) and 0xFF).toByte()
        }
        file.outputStream().use { it.write(header(bytes.size, sampleRate)); it.write(bytes) }
    }
}

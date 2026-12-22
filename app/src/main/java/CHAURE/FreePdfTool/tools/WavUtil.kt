package CHAURE.FreePdfTool.tools

import java.io.ByteArrayOutputStream
import java.io.IOException

// Concatenates WAV files produced by Android TextToSpeech into one WAV.
object WavUtil {

    private class Parsed(val fmtChunk: ByteArray, val formatTag: Int, val channels: Int, val sampleRate: Int, val bits: Int, val data: ByteArray, val extraChunks: List<ByteArray>)

    private fun le16(b: ByteArray, o: Int): Int = (b[o].toInt() and 0xFF) or ((b[o + 1].toInt() and 0xFF) shl 8)
    private fun le32(b: ByteArray, o: Int): Long =
        (b[o].toLong() and 0xFF) or ((b[o + 1].toLong() and 0xFF) shl 8) or ((b[o + 2].toLong() and 0xFF) shl 16) or ((b[o + 3].toLong() and 0xFF) shl 24)

    private fun parse(bytes: ByteArray): Parsed {
        if (bytes.size < 44 || String(bytes, 0, 4, Charsets.ISO_8859_1) != "RIFF" || String(bytes, 8, 4, Charsets.ISO_8859_1) != "WAVE") {
            throw IOException("Not a valid WAV file")
        }
        var i = 12
        var fmt: ByteArray? = null
        var formatTag = 0; var channels = 0; var sampleRate = 0; var bits = 0
        val dataParts = ByteArrayOutputStream()
        val extras = ArrayList<ByteArray>()
        while (i + 8 <= bytes.size) {
            val id = String(bytes, i, 4, Charsets.ISO_8859_1)
            val size = le32(bytes, i + 4).coerceAtMost((bytes.size - i - 8).toLong().coerceAtLeast(0)).toInt()
            val body = i + 8
            when (id) {
                "fmt " -> {
                    fmt = bytes.copyOfRange(body, body + size)
                    if (size >= 16) {
                        formatTag = le16(bytes, body)
                        channels = le16(bytes, body + 2)
                        sampleRate = le32(bytes, body + 4).toInt()
                        bits = le16(bytes, body + 14)
                    }
                }
                "data" -> dataParts.write(bytes, body, size)
                "LIST", "fact", "JUNK", "bext" -> if (size > 0 && size < 4096) extras.add(bytes.copyOfRange(i, body + size + (size and 1)).let { if (body + size + (size and 1) > bytes.size) bytes.copyOfRange(i, body + size) else it })
                else -> {}
            }
            i = body + size + (size and 1)
        }
        if (fmt == null) throw IOException("WAV file has no fmt chunk")
        val pcm = dataParts.toByteArray()
        if (pcm.isEmpty()) throw IOException("WAV file has no audio data")
        return Parsed(fmt, formatTag, channels, sampleRate, bits, pcm, extras)
    }

    fun durationMs(wav: ByteArray): Long {
        val p = parse(wav)
        val blockAlign = (p.channels * p.bits / 8).coerceAtLeast(1)
        return p.data.size.toLong() * 1000L / (blockAlign.toLong() * p.sampleRate.coerceAtLeast(1))
    }

    fun concat(wavs: List<ByteArray>, maxBytes: Int = 220 * 1024 * 1024): ByteArray {
        if (wavs.isEmpty()) throw IOException("No audio was generated")
        val parsed = wavs.map { parse(it) }
        val first = parsed.first()
        for (p in parsed) {
            if (p.formatTag != first.formatTag || p.channels != first.channels || p.sampleRate != first.sampleRate || p.bits != first.bits) {
                throw IOException("TTS produced incompatible audio chunks")
            }
        }
        var total = 0L
        for (p in parsed) total += p.data.size
        if (total > maxBytes) throw IOException("Audio is too long to build (${total / (1024 * 1024)} MB)")
        val bos = ByteArrayOutputStream((total + 4096).toInt())
        fun writeLe32(v: Long) {
            bos.write((v and 0xFF).toInt()); bos.write(((v shr 8) and 0xFF).toInt()); bos.write(((v shr 16) and 0xFF).toInt()); bos.write(((v shr 24) and 0xFF).toInt())
        }
        bos.write("RIFF".toByteArray(Charsets.ISO_8859_1))
        writeLe32(total + 36 + (if (first.fmtChunk.size > 16) 0 else 0))
        bos.write("WAVE".toByteArray(Charsets.ISO_8859_1))
        bos.write("fmt ".toByteArray(Charsets.ISO_8859_1))
        writeLe32(first.fmtChunk.size.toLong())
        bos.write(first.fmtChunk)
        for (ex in first.extraChunks) bos.write(ex)
        bos.write("data".toByteArray(Charsets.ISO_8859_1))
        writeLe32(total)
        for (p in parsed) bos.write(p.data)
        if (total % 2 == 1L) bos.write(0)
        return bos.toByteArray()
    }
}

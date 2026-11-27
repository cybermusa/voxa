package com.kotha.voice

import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaFormat
import java.io.ByteArrayOutputStream
import kotlin.math.min

/**
 * Compresses 16 kHz mono PCM into AAC (ADTS) at 32 kbps, about 8-10 times smaller than WAV.
 * Smaller uploads mean the text comes back faster, especially on weak internet.
 * Returns null if the phone's encoder is not available; the caller then sends WAV.
 */
object AacEncoder {
    private const val MIME = "audio/mp4a-latm"
    private const val BITRATE = 32_000

    fun encode(pcm: ByteArray, rate: Int = 16000): ByteArray? {
        if (pcm.size < 3200) return null
        var codec: MediaCodec? = null
        return try {
            codec = MediaCodec.createEncoderByType(MIME)
            val fmt = MediaFormat.createAudioFormat(MIME, rate, 1).apply {
                setInteger(MediaFormat.KEY_AAC_PROFILE, MediaCodecInfo.CodecProfileLevel.AACObjectLC)
                setInteger(MediaFormat.KEY_BIT_RATE, BITRATE)
                setInteger(MediaFormat.KEY_MAX_INPUT_SIZE, 16384)
            }
            codec.configure(fmt, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
            codec.start()

            val out = ByteArrayOutputStream(pcm.size / 6)
            val info = MediaCodec.BufferInfo()
            var inPos = 0
            var ptsUs = 0L
            var inputDone = false
            var outputDone = false
            var guard = 0
            while (!outputDone && guard++ < 20000) {
                if (!inputDone) {
                    val idx = codec.dequeueInputBuffer(5000)
                    if (idx >= 0) {
                        val buf = codec.getInputBuffer(idx)!!
                        buf.clear()
                        var n = min(buf.remaining(), pcm.size - inPos)
                        n -= n % 2
                        if (n <= 0) {
                            codec.queueInputBuffer(idx, 0, 0, ptsUs, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                            inputDone = true
                        } else {
                            buf.put(pcm, inPos, n)
                            codec.queueInputBuffer(idx, 0, n, ptsUs, 0)
                            ptsUs += (n / 2) * 1_000_000L / rate
                            inPos += n
                        }
                    }
                }
                val o = codec.dequeueOutputBuffer(info, 5000)
                if (o >= 0) {
                    if (info.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG == 0 && info.size > 0) {
                        val ob = codec.getOutputBuffer(o)!!
                        ob.position(info.offset)
                        ob.limit(info.offset + info.size)
                        val frame = ByteArray(info.size)
                        ob.get(frame)
                        out.write(adtsHeader(info.size + 7, rate))
                        out.write(frame)
                    }
                    codec.releaseOutputBuffer(o, false)
                    if (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) outputDone = true
                }
            }
            val result = out.toByteArray()
            // Sanity check: real AAC of speech is never this tiny.
            val seconds = pcm.size / (rate * 2.0)
            if (!outputDone || result.size < seconds * 800) null else result
        } catch (e: Exception) {
            null
        } finally {
            try { codec?.stop() } catch (_: Exception) {}
            try { codec?.release() } catch (_: Exception) {}
        }
    }

    private fun adtsHeader(packetLen: Int, rate: Int): ByteArray {
        val profile = 2 // AAC LC
        val freqIdx = when (rate) { 48000 -> 3; 44100 -> 4; 32000 -> 5; 24000 -> 6; 22050 -> 7; 16000 -> 8; 12000 -> 9; 11025 -> 10; else -> 11 }
        val chan = 1
        return byteArrayOf(
            0xFF.toByte(),
            0xF1.toByte(),
            (((profile - 1) shl 6) + (freqIdx shl 2) + (chan shr 2)).toByte(),
            (((chan and 3) shl 6) + (packetLen shr 11)).toByte(),
            ((packetLen and 0x7FF) shr 3).toByte(),
            (((packetLen and 7) shl 5) + 0x1F).toByte(),
            0xFC.toByte()
        )
    }
}

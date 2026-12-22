package com.kotha.voice

import android.annotation.SuppressLint
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import android.os.Handler
import android.os.Looper
import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.concurrent.Future
import java.util.concurrent.TimeUnit
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.sqrt

/**
 * Records the mic and turns speech into text with as little waiting after ✓ as possible.
 *
 * Streaming (default): the audio is sent over a live connection while you speak and the text builds up
 * in the background, so after ✓ only the last fraction of a second is left. If streaming is not
 * available or breaks, everything falls back to the normal way below, using the full recording.
 *
 * Normal way:
 *
 *  1. Pieces: in fast mode the audio is cut at natural pauses and each piece is written in the
 *     background while you keep talking (up to 4 at once).
 *  2. Speculation: the moment you pause, the unsent tail is sent too. If you press ✓ without
 *     saying anything more, that answer is already on its way (or done), so nothing new is sent.
 *  3. Piece size adapts to the free-tier rate limit, so we never trigger "too many requests".
 *  4. Silence is trimmed and audio is compressed before upload.
 *  5. Local punctuation cleanup runs in <1 ms; a script fix (rare) is strictly time-capped.
 */
class LiveTranscriber(private val prefs: Prefs, private val cb: Callback) {

    interface Callback {
        fun onFinal(text: String, speakMs: Long)
        /** [audio] is the full recording when it failed because of the network, so it can be retried later. */
        fun onFailed(message: String, audio: ByteArray?, speakMs: Long)
    }

    private val main = Handler(Looper.getMainLooper())
    private val pool: ExecutorService = Executors.newFixedThreadPool(4)
    private val client = GeminiClient(prefs)
    private val streaming = prefs.streamEnabled && prefs.apiKey.isNotBlank() && System.currentTimeMillis() >= prefs.streamBlockedUntil
    private val stream: LiveStream? = if (streaming) LiveStream(prefs) else null
    private val live = prefs.liveMode && !streaming

    private class Piece(val pcm: ByteArray, val future: Future<String?>)
    private val pieces = mutableListOf<Piece>()           // guarded by synchronized(pieces)
    @Volatile private var lastError: GeminiClient.GeminiException? = null

    /** A request sent at a pause, before we know whether it is the end. */
    private class Spec(val frameCount: Int, val pcm: ByteArray, val future: Future<String?>)
    private var spec: Spec? = null                         // recorder thread only (or after it stopped)

    private var record: AudioRecord? = null
    private var thread: Thread? = null
    @Volatile private var running = false
    @Volatile private var cancelled = false

    private val chunk = ByteArrayOutputStream()
    private val frameSpeech = ArrayList<Boolean>()
    private val frameEnds = ArrayList<Int>()
    private val session = ByteArrayOutputStream()
    private var chunkMs = 0L
    private var speechMs = 0L
    private var silenceRun = 0L
    private var noiseFloor = 300.0
    private var totalMs = 0L
    private var peak = 0

    @Volatile var level = 0f
        private set

    @SuppressLint("MissingPermission")
    fun start(): Boolean {
        val frame = SAMPLE_RATE / 10 // 100 ms
        val minBuf = AudioRecord.getMinBufferSize(SAMPLE_RATE, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT)
        if (minBuf <= 0) return false
        val r = try {
            AudioRecord(MediaRecorder.AudioSource.VOICE_RECOGNITION, SAMPLE_RATE,
                AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT, max(minBuf, frame * 4))
        } catch (e: Exception) { return false }
        if (r.state != AudioRecord.STATE_INITIALIZED) { r.release(); return false }
        try { r.startRecording() } catch (e: Exception) { r.release(); return false }

        // Open the connection now (TLS handshake) while the user is still talking.
        // Always warm up HTTPS even in streaming mode so any quick cleanup/conversion finishes in <1s.
        if (stream != null) stream.open()
        pool.execute { client.warmUp() }

        record = r
        running = true
        thread = Thread({
            val buf = ShortArray(frame)
            val bytes = ByteBuffer.allocate(frame * 2).order(ByteOrder.LITTLE_ENDIAN)
            while (running) {
                var got = 0
                while (got < frame && running) {
                    val n = r.read(buf, got, frame - got)
                    if (n <= 0) break
                    got += n
                }
                if (got <= 0) continue
                bytes.clear()
                var sum = 0.0
                var localPeak = 0
                for (i in 0 until got) {
                    val s = buf[i].toInt()
                    sum += (s * s).toDouble()
                    localPeak = max(localPeak, abs(s))
                    bytes.putShort(buf[i])
                }
                chunk.write(bytes.array(), 0, got * 2)
                session.write(bytes.array(), 0, got * 2)
                process(sqrt(sum / got), localPeak, got * 1000L / SAMPLE_RATE, if (stream != null) bytes.array().copyOf(got * 2) else null)
            }
        }, "voxa-mic")
        thread?.priority = Thread.MAX_PRIORITY
        thread?.start()
        return true
    }

    private val preroll = ArrayDeque<ByteArray>()
    private var streamSending = false

    /**
     * Streaming: only talking (plus a little before and after) is sent. After a clear pause the server is told
     * "that part is over", which makes it finish that text right away instead of waiting.
     */
    private fun streamFrame(s: LiveStream, frame: ByteArray, rms: Double) {
        val talking = rms > max(220.0, noiseFloor * 2.0)
        if (talking) {
            if (!streamSending) {
                while (preroll.isNotEmpty()) s.sendAudio(preroll.removeFirst(), false)
                streamSending = true
            }
            s.sendAudio(frame, true)
        } else if (streamSending) {
            s.sendAudio(frame, false)
            if (silenceRun >= STREAM_FLUSH_MS) { s.flush(); streamSending = false }
        } else {
            preroll.addLast(frame)
            while (preroll.size > PREROLL_FRAMES) preroll.removeFirst()
        }
    }

    private fun process(rms: Double, localPeak: Int, ms: Long, frame: ByteArray? = null) {
        peak = max(peak, localPeak)
        level = level * 0.55f + (localPeak / 11000f).coerceIn(0f, 1f) * 0.45f
        chunkMs += ms
        totalMs += ms

        val threshold = max(350.0, noiseFloor * 2.6)
        val speech = rms > threshold
        frameSpeech.add(speech)
        frameEnds.add(chunk.size())
        if (speech) {
            speechMs += ms
            silenceRun = 0
            spec = null // speaking again: the earlier guess is no longer the end
        } else {
            silenceRun += ms
            noiseFloor = noiseFloor * 0.96 + rms * 0.04
        }

        if (stream != null && frame != null) { streamFrame(stream, frame, rms); if (totalMs >= MAX_TOTAL_MS) running = false; return }

        val budget = RateBudget.left()
        if (live) {
            if (chunkMs >= RateBudget.minPieceMs() && silenceRun >= PAUSE_MS && speechMs >= 700) cut()
            else if (chunkMs >= MAX_PIECE_MS) cut()
            else if (spec == null && silenceRun >= SPEC_PAUSE_MS && speechMs >= 400 && budget >= 3) speculate()
        } else if (spec == null && silenceRun >= SPEC_PAUSE_MS && speechMs >= 400 && chunkMs <= 30_000 && budget >= 3) {
            speculate()
        }
        if (totalMs >= MAX_TOTAL_MS) running = false
    }

    val isRunning get() = running

    /** Current piece with the silence before and after the speech removed. */
    private fun trimmedChunk(): ByteArray? {
        val first = frameSpeech.indexOfFirst { it }
        if (first < 0) return null
        val last = frameSpeech.indexOfLast { it }
        val all = chunk.toByteArray()
        val startFrame = (first - KEEP_BEFORE).coerceAtLeast(0)
        val endFrame = (last + KEEP_AFTER).coerceAtMost(frameEnds.size - 1)
        val startByte = if (startFrame == 0) 0 else frameEnds[startFrame - 1]
        return all.copyOfRange(startByte, frameEnds[endFrame])
    }

    private fun speculate() {
        val pcm = trimmedChunk() ?: return
        val ctx = doneContext()
        // Treat mid-recording speculative chunks as fragments so the model does not insert stray "।" at brief pauses.
        spec = Spec(frameSpeech.size, pcm, pool.submit<String?> { transcribeWithRetry(pcm, ctx, fragment = live) })
    }

    /** Ends the current piece. Reuses the speculative request if nothing was said after it. */
    private fun cut(minSpeechMs: Long = 300, final: Boolean = false) {
        val s = spec
        val reusable = s != null && (s.frameCount until frameSpeech.size).none { frameSpeech[it] }
        if (reusable && s != null) {
            synchronized(pieces) { pieces.add(Piece(s.pcm, s.future)) }
        } else if (speechMs >= minSpeechMs) {
            trimmedChunk()?.let { pcm ->
                val ctx = doneContext()
                val f = pool.submit<String?> { transcribeWithRetry(pcm, ctx, fragment = live && !final) }
                synchronized(pieces) { pieces.add(Piece(pcm, f)) }
            }
        }
        spec = null
        chunk.reset(); frameSpeech.clear(); frameEnds.clear()
        chunkMs = 0; speechMs = 0; silenceRun = 0
    }

    /**
     * No earlier text is sent along with a piece any more: some newer models wrote the "context" into their
     * answer again, which made the same sentences appear twice. Punctuation across pieces is fixed by the
     * fragment flag and the final pass instead.
     */
    private fun doneContext(): String = ""

    private fun transcribeWithRetry(pcm: ByteArray, context: String, fragment: Boolean): String? {
        val waits = longArrayOf(800, 2000, 4500)
        var attempt = 0
        while (!cancelled) {
            try {
                RateBudget.record()
                return client.transcribePcm(pcm, context, fragment)
            } catch (e: GeminiClient.GeminiException) {
                lastError = e
                if (!e.retryable || attempt >= waits.size) return null
                Thread.sleep(waits[attempt++])
            } catch (e: Exception) {
                lastError = GeminiClient.GeminiException(e.message ?: "")
                return null
            }
        }
        return null
    }

    /** Stop recording, send what is left, and deliver the full text as soon as every piece is done. */
    fun finish() {
        running = false
        thread?.join(1500)
        stopMic()
        val speakMs = totalMs
        if (peak < 150) {
            cancelled = true
            stream?.close()
            pool.shutdownNow()
            cb.onFailed(L.t("মাইক থেকে কোনো শব্দ আসেনি। অন্য কোনো অ্যাপ মাইক ব্যবহার করছে কি?", "No sound from the mic. Is another app using it?"), null, speakMs)
            return
        }
        if (stream != null) { finishStreaming(stream, speakMs); return }
        cut(minSpeechMs = 200, final = true)
        Thread({
            val list = synchronized(pieces) { pieces.toList() }
            val texts = list.map { p -> try { p.future.get() } catch (_: Exception) { null } }.toMutableList()
            // One more try for failed pieces (the network may be back now).
            for (i in texts.indices) {
                if (texts[i] != null || cancelled) continue
                texts[i] = try { RateBudget.record(); client.transcribePcm(list[i].pcm, "") }
                catch (e: GeminiClient.GeminiException) { lastError = e; null }
            }
            if (cancelled) return@Thread
            val failed = texts.any { it == null }
            val joinedText = client.cleanLocalPunctuation(LiveStream.collapseRepeats(joined(texts)))
            // Instant local cleanup only. A model pass runs just when the text is in the wrong script (rare).
            val text = if (!failed && joinedText.isNotBlank()) {
                when {
                    client.needsConversion(joinedText) -> finishConversion(joinedText)
                    else -> LiveStream.stripForeignScripts(joinedText)
                }
            } else joinedText
            val err = lastError
            val audio = if (failed) session.toByteArray() else null
            main.post {
                if (cancelled) return@post
                when {
                    failed -> cb.onFailed(
                        if (err?.code == -1) L.t("নেট দুর্বল। রেকর্ডিং ইতিহাসে রাখা হয়েছে, পরে আবার পাঠান", "Weak internet. The recording is saved in History, send it again later")
                        else (err?.userMessage ?: L.t("লেখা যায়নি", "Could not write it")) + L.t("। রেকর্ডিং ইতিহাসে রাখা হয়েছে", ". The recording is saved in History"),
                        audio, speakMs)
                    texts.isEmpty() -> cb.onFailed(L.t("কোনো কথা শোনা যায়নি। মাইকের কাছে একটু জোরে বলুন", "No speech heard. Speak a little louder, closer to the mic"), null, speakMs)
                    text.isBlank() -> cb.onFailed(L.t("কোনো কথা বোঝা যায়নি", "Could not understand any speech"), null, speakMs)
                    else -> cb.onFinal(text, speakMs)
                }
            }
            pool.shutdown()
        }, "voxa-finish").apply { priority = Thread.MAX_PRIORITY }.start()
    }

    /** Streaming finish: flush, take the text that is already there, only a fraction of a second is left. */
    private fun finishStreaming(s: LiveStream, speakMs: Long) {
        Thread({
            var text = try { s.finish() } catch (_: Exception) { null }
            val hadSpeech = speechMs >= 300
            val streamError = s.failed
            s.close()
            if (cancelled) return@Thread
            var failed = false
            if (text.isNullOrBlank() && hadSpeech) {
                // Streaming gave nothing: write the whole recording the normal way, so nothing is lost.
                val whole = if (session.size() > 0) session.toByteArray() else null
                val r = if (whole != null) transcribeWithRetry(whole, "", false) else null
                if (r == null) failed = true else text = r
            }
            if (cancelled) return@Thread
            var out = client.cleanLocalPunctuation(LiveStream.collapseRepeats(text.orEmpty()))
            // Fast conditional cleanup over the already-warmed HTTPS connection, strictly time-capped.
            if (!failed && out.isNotBlank()) {
                out = when {
                    client.needsConversion(out) -> finishConversion(out)
                    else -> LiveStream.stripForeignScripts(out)
                }
            }
            val err = lastError
            val audio = if (failed) session.toByteArray() else null
            main.post {
                if (cancelled) return@post
                when {
                    failed -> cb.onFailed(
                        if (err?.code == -1) L.t("নেট দুর্বল। রেকর্ডিং ইতিহাসে রাখা হয়েছে, পরে আবার পাঠান", "Weak internet. The recording is saved in History, send it again later")
                        else (err?.userMessage ?: streamError ?: L.t("লেখা যায়নি", "Could not write it")).take(120) + L.t("। রেকর্ডিং ইতিহাসে রাখা হয়েছে", ". The recording is saved in History"),
                        audio, speakMs)
                    out.isBlank() && !hadSpeech -> cb.onFailed(L.t("কোনো কথা শোনা যায়নি। মাইকের কাছে একটু জোরে বলুন", "No speech heard. Speak a little louder, closer to the mic"), null, speakMs)
                    out.isBlank() -> cb.onFailed(L.t("কোনো কথা বোঝা যায়নি", "Could not understand any speech"), null, speakMs)
                    else -> cb.onFinal(out, speakMs)
                }
            }
            pool.shutdown()
        }, "voxa-finish").apply { priority = Thread.MAX_PRIORITY }.start()
    }

    fun cancel() {
        stream?.close()
        cancelled = true
        running = false
        thread?.join(500)
        stopMic()
        pool.shutdownNow()
    }

    private fun stopMic() {
        record?.let {
            try { it.stop() } catch (_: Exception) {}
            it.release()
        }
        record = null
        level = 0f
    }

    /** Tracks requests in the last minute so piece size can adapt to the free-tier limit. */
    private object RateBudget {
        private const val PER_MINUTE = 10
        private val times = ArrayDeque<Long>()
        @Synchronized fun record() { times.addLast(System.currentTimeMillis()) }
        @Synchronized private fun used(): Int {
            val cut = System.currentTimeMillis() - 60_000
            while (times.isNotEmpty() && times.first() < cut) times.removeFirst()
            return times.size
        }
        fun left() = PER_MINUTE - used()
        /** Small pieces while there is room, bigger ones when close to the limit. */
        fun minPieceMs(): Long = when (used()) {
            in 0..3 -> 3_500L
            in 4..6 -> 6_000L
            else -> 10_000L
        }
    }

    /**
     * Translation / script fix of the final text. Long text is split at sentence ends and converted in parallel,
     * so the wait grows slowly with length. Letters from other scripts (Hindi, Arabic, Urdu, Japanese ...) that
     * survive are removed locally, which takes no time.
     */
    private fun finishConversion(text: String): String {
        val chunks = splitForConvert(text)
        val longest = chunks.maxOf { it.length }
        // Mode 0 only repairs stray foreign words (short wait, then they are removed locally).
        // Modes 1 and 2 must convert the text, so they wait as long as the length needs.
        val waitMs = if (prefs.languageMode == 0) 2_000L else (2_000L + longest * 8L).coerceAtMost(7_000L)
        val futures = chunks.map { c -> pool.submit<String> { client.convert(c, (waitMs + 500).toInt()) } }
        val deadline = System.currentTimeMillis() + waitMs
        val parts = futures.mapIndexed { i, f ->
            try { f.get(max(1L, deadline - System.currentTimeMillis()), TimeUnit.MILLISECONDS) }
            catch (_: Exception) { f.cancel(true); chunks[i] }
        }
        val joinedParts = if (parts.size == 1) parts[0] else parts.joinToString(" ")
        return LiveStream.stripForeignScripts(client.cleanLocalPunctuation(joinedParts))
    }

    private fun splitForConvert(text: String): List<String> {
        if (text.length < 260) return listOf(text)
        val sentences = Regex("(?<=[\u0964.?!])\\s+").split(text).filter { it.isNotBlank() }
        if (sentences.size < 2) return listOf(text)
        val count = (text.length / 200).coerceIn(2, 3)
        val target = text.length / count + 1
        val chunks = mutableListOf<String>()
        val sb = StringBuilder()
        for (sentence in sentences) {
            if (sb.isNotEmpty() && sb.length + sentence.length > target && chunks.size < count - 1) { chunks.add(sb.toString()); sb.clear() }
            if (sb.isNotEmpty()) sb.append(' ')
            sb.append(sentence)
        }
        if (sb.isNotEmpty()) chunks.add(sb.toString())
        return chunks
    }

    companion object {
        const val SAMPLE_RATE = 16000
        private const val MAX_PIECE_MS = 16_000L
        private const val PAUSE_MS = 500L
        private const val SPEC_PAUSE_MS = 400L
        private const val STREAM_FLUSH_MS = 500L
        private const val PREROLL_FRAMES = 4
        private const val MAX_TOTAL_MS = 10 * 60 * 1000L
        private const val KEEP_BEFORE = 3
        private const val KEEP_AFTER = 4

        /** Joins the texts of the pieces. A piece that only says again what is already there is left out. */
        fun joined(list: List<String?>): String {
            val sb = StringBuilder()
            for (p in list) {
                val t = p?.trim().orEmpty()
                if (t.isEmpty()) continue
                if (sb.isEmpty()) { sb.append(t); continue }
                if (t.none { it.isLetterOrDigit() }) { sb.append(t); continue } // only punctuation: attach it
                val before = sb.toString()
                val merged = LiveStream.mergeText(before, t, true)
                if (t.first() in ".,?!।;:)" && merged == "$before $t") sb.append(t)
                else { sb.setLength(0); sb.append(merged) }
            }
            return sb.toString()
        }

        fun wordCount(text: String) = text.split(Regex("\\s+")).count { it.any(Char::isLetterOrDigit) }
    }
}

object Wav {
    fun wrap(pcm: ByteArray, rate: Int): ByteArray {
        val b = ByteBuffer.allocate(44).order(ByteOrder.LITTLE_ENDIAN)
        b.put("RIFF".toByteArray()); b.putInt(36 + pcm.size)
        b.put("WAVE".toByteArray())
        b.put("fmt ".toByteArray()); b.putInt(16)
        b.putShort(1); b.putShort(1)
        b.putInt(rate); b.putInt(rate * 2)
        b.putShort(2); b.putShort(16)
        b.put("data".toByteArray()); b.putInt(pcm.size)
        return b.array() + pcm
    }
}

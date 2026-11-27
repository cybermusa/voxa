package com.kotha.voice

import android.util.Base64
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import okio.ByteString
import org.json.JSONObject
import java.util.concurrent.TimeUnit

/**
 * Live speech-to-text over one WebSocket to Gemini's Live API (model gemini-3.5-transcribe-live).
 *
 * Audio goes out while the person is still speaking and the text comes back in pieces, so when ✓ is
 * pressed only the last fraction of a second is still being worked on. Nothing here touches the screen.
 *
 *  - [sendAudio]: 16 kHz mono PCM frames. They are held back until the session is ready (no audio lost).
 *  - [flush]: "this stretch of speech is over", the server then finalizes its text right away.
 *  - [finish]: flush, wait for the last piece (with a time limit), return the whole text or null.
 */
class LiveStream(private val prefs: Prefs, private val endpoint: String = ENDPOINT) {

    private val lock = Object()
    private var ws: WebSocket? = null
    private var ready = false
    private var closed = false
    private var failure: String? = null
    private var variant = if (prefs.streamNoMode) 1 else 0
    private var gen = 0 // which connection is current, so late events of an old one are ignored
    private val queue = ArrayList<String>()

    private val finals = StringBuilder()
    private var interim = ""
    private var segStart = true

    // Ordering counters: which came last, speech or flush?
    private var seq = 0
    private var lastSpeechSeq = 0
    private var lastFlushSeq = 0
    private var needFinal = false
    private var lastActivityAt = 0L
    private var readyAt = 0L

    private fun now() = System.nanoTime() / 1_000_000
    private val log = ArrayList<String>()
    private val startedAt = now()

    val failed: String? get() = synchronized(lock) { failure }

    /** Start connecting. Returns at once; the connection is made in the background. */
    fun open() {
        connect()
    }

    private fun connect() {
        val key = prefs.apiKey
        val url = if (endpoint.contains("?")) endpoint else "$endpoint?key=$key"
        val req = try { Request.Builder().url(url).build() } catch (e: Exception) { fail("bad url"); return }
        note("connect variant=$variant")
        ws = HTTP.newWebSocket(req, Listener(++gen))
    }

    private fun setupJson(): String {
        val transcription = JSONObject().put("languageCodes", org.json.JSONArray())
        if (variant == 0) transcription.put("mode", if (prefs.cleanMode) "SMART" else "VERBATIM")
        return JSONObject().put("setup", JSONObject()
            .put("model", "models/$MODEL")
            .put("generationConfig", JSONObject().put("responseModalities", org.json.JSONArray().put("TEXT")))
            .put("inputAudioTranscription", transcription)
            .put("realtimeInputConfig", JSONObject().put("automaticActivityDetection", JSONObject().put("disabled", false)))
        ).toString()
    }

    /** One frame of 16 kHz mono 16-bit PCM. [speech] marks frames that contain talking. */
    fun sendAudio(pcm: ByteArray, speech: Boolean) {
        val data = Base64.encodeToString(pcm, Base64.NO_WRAP)
        val msg = "{\"realtimeInput\":{\"audio\":{\"data\":\"$data\",\"mimeType\":\"audio/pcm;rate=16000\"}}}"
        synchronized(lock) {
            if (speech) { lastSpeechSeq = ++seq; needFinal = true }
            out(msg)
        }
    }

    /** The speaker paused: ask the server to finalize the text of what it has heard so far. */
    fun flush() {
        synchronized(lock) { flushLocked() }
    }

    private fun flushLocked() {
        if (lastSpeechSeq > lastFlushSeq) {
            out("{\"realtimeInput\":{\"audioStreamEnd\":true}}")
            lastFlushSeq = ++seq
            segStart = true
        }
    }

    private fun out(msg: String) {
        if (failure != null || closed) return
        if (!ready) queue.add(msg) else ws?.send(msg)
    }

    /**
     * Ends the stretch of speech and waits for the last text. Returns the full text, or null if the
     * stream broke before everything arrived (the caller then falls back to a normal request).
     */
    fun finish(maxWaitMs: Long = 3500): String? {
        val begin = now()
        synchronized(lock) {
            flushLocked()
            while (true) {
                val now = now()
                if (failure != null) {
                    // Everything that had been finalized before the break is still good, unless text is missing.
                    return if (!needFinal && finals.isNotBlank()) finals.toString().trim() else null
                }
                if (ready && !needFinal && now - lastActivityAt >= QUIET_MS) break
                val deadline = if (!ready) begin + minOf(maxWaitMs, NOT_READY_MS)
                    else minOf(maxOf(readyAt, begin) + maxWaitMs, begin + HARD_WAIT_MS)
                if (now >= deadline) {
                    if (!ready) { fail("never became ready"); return null }
                    break
                }
                try { lock.wait(minOf(50L, (deadline - now).coerceAtLeast(1L))) } catch (_: InterruptedException) { return null }
            }
            val out = StringBuilder(finals)
            if (needFinal && interim.isNotBlank()) {
                // The last final did not arrive in time: use the newest guess instead of losing the words.
                val g = interim.trim()
                if (out.isNotBlank() && g.startsWith(out.toString().trim())) { out.setLength(0); out.append(g) }
                else { if (out.isNotEmpty() && !out.last().isWhitespace()) out.append(' '); out.append(g) }
            }
            note("done in ${now() - begin} ms, ${out.length} chars, final=${!needFinal}")
            return out.toString().trim()
        }
    }

    fun close() {
        synchronized(lock) {
            if (closed) return
            closed = true
            lock.notifyAll()
        }
        try { ws?.close(1000, null) } catch (_: Exception) {}
        saveLog()
    }

    // ---------------------------------------------------------------- incoming

    private fun onMessage(raw: String) {
        val json = try { JSONObject(raw) } catch (_: Exception) { return }
        synchronized(lock) {
            if (log.size < 40) note("← " + raw.take(220))
            when {
                json.has("setupComplete") -> {
                    ready = true
                    readyAt = now()
                    for (m in queue) ws?.send(m)
                    queue.clear()
                    note("ready after ${readyAt - startedAt} ms")
                }
                json.has("error") -> { failLocked("server error: " + json.opt("error").toString().take(160)); return }
                json.has("serverContent") -> {
                    val sc = json.optJSONObject("serverContent") ?: return
                    val fin = text(sc, "inputTranscription", "input_transcription")
                    val mid = text(sc, "interimInputTranscription", "interim_input_transcription")
                    if (mid != null && fin == null) {
                        interim = mid
                        lastActivityAt = now()
                    }
                    if (fin != null && fin.isNotEmpty()) {
                        appendFinal(fin)
                        interim = ""
                        lastActivityAt = now()
                        // Only counts as "the last words are in" if we had already said the speech is over.
                        if (lastFlushSeq > lastSpeechSeq) needFinal = false
                    }
                }
            }
            lock.notifyAll()
        }
    }

    private fun text(sc: JSONObject, vararg keys: String): String? {
        for (k in keys) sc.optJSONObject(k)?.let { if (it.has("text")) return it.optString("text") }
        return null
    }

    private fun appendFinal(s: String) {
        if (finals.isEmpty()) { finals.append(s.trimStart()); segStart = false; return }
        val prev = finals.last()
        if (!prev.isWhitespace() && !s.first().isWhitespace() && (segStart || prev in ".,?!।;:")) finals.append(' ')
        finals.append(s)
        segStart = false
    }

    // ---------------------------------------------------------------- failures

    private fun fail(reason: String) = synchronized(lock) { failLocked(reason) }

    private fun failLocked(reason: String, blockForMs: Long = 0L) {
        if (failure == null) {
            failure = reason
            note("FAILED: $reason")
            if (blockForMs > 0) prefs.streamBlockedUntil = System.currentTimeMillis() + blockForMs
        }
        lock.notifyAll()
    }

    private fun onServerClose(code: Int, reason: String) {
        synchronized(lock) {
            if (closed || failure != null) return
            note("closed $code $reason")
            if (!ready && variant == 0 && Regex("mode|unknown name|invalid", RegexOption.IGNORE_CASE).containsMatchIn(reason)) {
                // The optional "mode" setting was not accepted: try again without it (keeps the queued audio).
                variant = 1
                prefs.streamNoMode = true
                connect()
                return
            }
            val permanent = Regex("not found|not supported|permission|unauthor|api key|billing|not available", RegexOption.IGNORE_CASE).containsMatchIn(reason)
            val quota = Regex("quota|exceeded|resource|rate", RegexOption.IGNORE_CASE).containsMatchIn(reason)
            failLocked("closed $code $reason", when { permanent -> HOURS_6; quota -> MIN_30; else -> 0L })
        }
    }

    private inner class Listener(private val id: Int) : WebSocketListener() {
        private var ended = false
        private fun current() = id == gen
        override fun onOpen(webSocket: WebSocket, response: Response) {
            if (!current()) { webSocket.close(1000, null); return }
            ws = webSocket
            note("open")
            webSocket.send(setupJson())
        }
        override fun onMessage(webSocket: WebSocket, text: String) { if (current()) this@LiveStream.onMessage(text) }
        override fun onMessage(webSocket: WebSocket, bytes: ByteString) { if (current()) this@LiveStream.onMessage(bytes.utf8()) }
        override fun onClosing(webSocket: WebSocket, code: Int, reason: String) {
            webSocket.close(1000, null)
            if (current() && !ended) { ended = true; onServerClose(code, reason) }
        }
        override fun onClosed(webSocket: WebSocket, code: Int, reason: String) {
            if (current() && !ended) { ended = true; onServerClose(code, reason) }
        }
        override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
            if (!current() || ended) return
            ended = true
            val code = response?.code ?: 0
            synchronized(lock) {
                if (closed) return
                failLocked("${t.javaClass.simpleName}: ${t.message} (http $code)", when (code) {
                    400, 401, 403, 404 -> HOURS_6
                    429 -> MIN_30
                    else -> 0L
                })
            }
        }
    }

    private fun note(s: String) {
        if (log.size < 60) log.add("${now() - startedAt} ms  $s")
    }

    private fun saveLog() {
        val text = synchronized(lock) { log.joinToString("\n") }
        // Never write the key anywhere.
        prefs.streamLog = text.replace(prefs.apiKey.ifBlank { "\u0000" }, "…")
    }

    companion object {
        const val MODEL = "gemini-3.5-transcribe-live"
        const val ENDPOINT = "wss://generativelanguage.googleapis.com/ws/google.ai.generativelanguage.v1beta.GenerativeService.BidiGenerateContent"
        private const val QUIET_MS = 220L
        private const val HARD_WAIT_MS = 9_000L
        private const val NOT_READY_MS = 2_500L // connection still not up at ✓: go the normal way instead of waiting
        private const val HOURS_6 = 6L * 60 * 60 * 1000
        private const val MIN_30 = 30L * 60 * 1000

        private val HTTP: OkHttpClient by lazy {
            OkHttpClient.Builder()
                .connectTimeout(10, TimeUnit.SECONDS)
                .writeTimeout(10, TimeUnit.SECONDS)
                .readTimeout(0, TimeUnit.MILLISECONDS)
                .pingInterval(15, TimeUnit.SECONDS)
                .retryOnConnectionFailure(true)
                .build()
        }
    }
}

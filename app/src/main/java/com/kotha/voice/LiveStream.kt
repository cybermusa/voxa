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
        // Explicit language hints prevent auto-detection from drifting into Hindi (Devanagari) or Arabic/Urdu.
        // English-only mode keeps automatic detection: with a Bengali hint first, English speech could come
        // out in Bengali letters and then depend on the slower conversion step.
        val codes = org.json.JSONArray().apply {
            when (prefs.languageMode) {
                1 -> put("bn-BD")
                2 -> {}
                else -> { put("bn-BD"); put("en-US") }
            }
        }
        val transcription = JSONObject().put("languageCodes", codes)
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
                // The server is slow to finalize the last words, but its live guess has stopped changing:
                // take the guess now instead of waiting for the final text.
                if (ready && needFinal && interim.isNotBlank() && now - begin >= EARLY_GUESS_MS &&
                    now - lastActivityAt >= GUESS_STABLE_MS) {
                    note("using the live guess after ${now - begin} ms")
                    break
                }
                val deadline = if (!ready) begin + minOf(maxWaitMs, NOT_READY_MS)
                    else minOf(maxOf(readyAt, begin) + maxWaitMs, begin + HARD_WAIT_MS)
                if (now >= deadline) {
                    if (!ready) { fail("never became ready"); return null }
                    break
                }
                try { lock.wait(minOf(50L, (deadline - now).coerceAtLeast(1L))) } catch (_: InterruptedException) { return null }
            }
            var out = finals.toString()
            // The last final did not arrive in time: use the newest guess instead of losing the words.
            if (needFinal && interim.isNotBlank()) out = mergeText(out, interim, true)
            out = collapseRepeats(out).trim()
            note("done in ${now() - begin} ms, ${out.length} chars, final=${!needFinal}")
            return out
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
            note("← " + raw.take(500))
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
        val merged = mergeText(finals.toString(), s, segStart)
        finals.setLength(0)
        finals.append(merged)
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
        if (log.size < 120) log.add("${now() - startedAt} ms  $s")
    }

    private fun saveLog() {
        val text = synchronized(lock) { log.joinToString("\n") }
        // Never write the key anywhere.
        prefs.streamLog = text.replace(prefs.apiKey.ifBlank { "\u0000" }, "…")
    }

    companion object {
        /** Letters and digits only, lower case: used to compare texts that differ only in spaces or punctuation. */
        private fun norm(t: String) = buildString {
            for (c in t) {
                val type = Character.getType(c)
                // Bengali vowel signs and the hasanta are "marks", not letters: they must stay, or different words look alike.
                if (c.isLetterOrDigit() || type == Character.NON_SPACING_MARK.toInt() || type == Character.COMBINING_SPACING_MARK.toInt()) append(c.lowercaseChar())
            }
        }

        /**
         * Adds [add] to [cur] without ever doubling words. Handles a text that arrives twice, a text that
         * already contains everything before it, and a text that starts with the end of the previous one.
         */
        fun mergeText(cur: String, add: String, newSegment: Boolean): String {
            val a = add.trim()
            if (a.isEmpty()) return cur
            val c = cur.trimEnd()
            if (c.isEmpty()) return a
            val nc = norm(c)
            val na = norm(a)
            if (na.isEmpty()) return cur
            if (na.length >= 8 && nc.endsWith(na)) return cur // same text again (short ones may be said twice on purpose)
            if (na.length > nc.length && na.contains(nc)) return a // it already includes what we had
            // Nearly the same words as the end of what we have (spelling or punctuation differs slightly): a repeat.
            val tokA = a.split(Regex("\\s+")).map { norm(it) }.filter { it.isNotEmpty() }
            val tokC = c.split(Regex("\\s+")).map { norm(it) }.filter { it.isNotEmpty() }
            if (tokA.size >= 3 && tokC.size >= tokA.size && similar(tokC.takeLast(tokA.size), tokA)) return cur
            // The same speech written again with different wording (a re-transcription): keep one copy.
            if (tokA.size >= 6 && tokC.size >= 6) {
                if (coverage(tokA, tokC) >= 0.7 && tokA.size <= tokC.size * 1.2) return cur   // only repeats what we have
                if (coverage(tokC, tokA) >= 0.7 && tokA.size >= tokC.size * 0.9) return a     // contains everything we have, plus more
            }
            var tail = a
            val maxK = minOf(c.length, a.length)
            for (k in maxK downTo 12) {                     // starts with the end of the previous text
                if (c.endsWith(a.take(k))) { tail = a.drop(k).trimStart(); break }
            }
            if (tail.isEmpty()) return cur
            val sep = if (tail !== a || add.first().isWhitespace() || newSegment || c.last() in ".,?!।;:") " " else ""
            return c + sep + tail
        }

        /** Share of the words in [x] that also appear in [y] (each word of [y] used once). */
        private fun coverage(x: List<String>, y: List<String>): Double {
            if (x.isEmpty()) return 0.0
            val pool = HashMap<String, Int>()
            for (w in y) pool[w] = (pool[w] ?: 0) + 1
            var hit = 0
            for (w in x) { val n = pool[w] ?: 0; if (n > 0) { hit++; pool[w] = n - 1 } }
            return hit.toDouble() / x.size
        }

        /** True if the two word lists are almost the same (at least 75% of the words match in place). */
        private fun similar(x: List<String>, y: List<String>): Boolean {
            if (x.size != y.size || x.isEmpty()) return false
            var same = 0
            for (i in x.indices) if (x[i] == y[i]) same++
            return same.toDouble() / x.size >= 0.75
        }

        /**
         * Removes letters from scripts other than Bengali and Latin (Japanese, Chinese, Korean, Hindi, Arabic,
         * Cyrillic ...) that the speech model sometimes adds by mistake. Pure local work, takes microseconds.
         */
        fun stripForeignScripts(text: String): String {
            var changed = false
            val sb = StringBuilder(text.length)
            var i = 0
            while (i < text.length) {
                val cp = text.codePointAt(i)
                val n = Character.charCount(cp)
                val script = try { Character.UnicodeScript.of(cp) } catch (_: Exception) { Character.UnicodeScript.COMMON }
                val keep = when {
                    script == Character.UnicodeScript.BENGALI || script == Character.UnicodeScript.LATIN ||
                        script == Character.UnicodeScript.INHERITED -> true
                    script == Character.UnicodeScript.COMMON -> cp !in 0x3001..0x303F && cp !in 0xFF01..0xFF65 // CJK and full-width punctuation
                    else -> false
                }
                if (keep) sb.appendCodePoint(cp) else { changed = true; if (cp == 0x3000) sb.append(' ') }
                i += n
            }
            if (!changed) return text
            return sb.toString().replace(Regex("[ \\t]{2,}"), " ").replace(Regex(" +([,.?!।;:])"), "$1").trim()
        }

        /** If the whole text (or a sentence) came out twice in a row, keep one. */
        fun collapseRepeats(text: String): String {
            val t = text.trim()
            if (t.isEmpty()) return t
            // Whole text repeated: "A A" -> "A"
            val words = t.split(Regex("\\s+"))
            if (words.size >= 2 && words.size % 2 == 0) {
                val half = words.size / 2
                val first = words.subList(0, half).joinToString("")
                val second = words.subList(half, words.size).joinToString("")
                if (norm(first) == norm(second) && norm(first).isNotEmpty()) return words.subList(0, half).joinToString(" ")
                val tx = words.subList(0, half).map { norm(it) }.filter { it.isNotEmpty() }
                val ty = words.subList(half, words.size).map { norm(it) }.filter { it.isNotEmpty() }
                if (tx.size >= 3 && similar(tx, ty)) return words.subList(0, half).joinToString(" ")
            }
            // The same sentence twice in a row
            val parts = Regex("[^.?!।]+[.?!।]*\\s*").findAll(t).map { it.value.trim() }.filter { it.isNotEmpty() }.toList()
            if (parts.size < 2) return t
            val kept = ArrayList<String>()
            for (p in parts) if (kept.isEmpty() || norm(kept.last()) != norm(p)) kept.add(p)
            // The whole speech written twice with different wording: keep the longer copy.
            if (kept.size >= 2) for (i in 1 until kept.size) {
                val left = kept.subList(0, i).joinToString(" ")
                val right = kept.subList(i, kept.size).joinToString(" ")
                val tl = left.split(Regex("\\s+")).map { norm(it) }.filter { it.isNotEmpty() }
                val tr = right.split(Regex("\\s+")).map { norm(it) }.filter { it.isNotEmpty() }
                if (tl.size < 5 || tr.size < 5) continue
                val small = if (tl.size <= tr.size) tl else tr
                val big = if (tl.size <= tr.size) tr else tl
                if (small.size >= big.size * 0.6 && coverage(small, big) >= 0.7) return if (tl.size > tr.size) left else right
            }
            return kept.joinToString(" ")
        }

        const val MODEL = "gemini-3.5-transcribe-live"
        const val ENDPOINT = "wss://generativelanguage.googleapis.com/ws/google.ai.generativelanguage.v1beta.GenerativeService.BidiGenerateContent"
        private const val QUIET_MS = 120L
        private const val EARLY_GUESS_MS = 350L   // how long ✓ waits for the final text at least
        private const val GUESS_STABLE_MS = 150L   // the live guess must have been unchanged for this long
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

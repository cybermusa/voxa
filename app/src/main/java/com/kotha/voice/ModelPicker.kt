package com.kotha.voice

/**
 * Finds a Gemini model that works on the free tier for this key.
 * It ranks the "flash" models (newest stable first), then tries them one by one with a tiny request
 * and keeps the first one that answers. Rechecked once a day, and immediately if the current model
 * disappears or loses its free quota.
 */
object ModelPicker {

    private const val RECHECK_MS = 24 * 60 * 60 * 1000L
    private val lock = Any()

    /** Returns the chosen model, or null if nothing worked (the current one is kept). Call off the main thread. */
    fun pick(prefs: Prefs, force: Boolean = false, exclude: Set<String> = emptySet()): String? = synchronized(lock) {
        if (prefs.apiKey.isBlank()) return null
        val fresh = System.currentTimeMillis() - prefs.autoModelCheckedAt < RECHECK_MS
        if (!force && fresh && prefs.autoModel.isNotBlank()) return prefs.autoModel

        val client = GeminiClient(prefs)
        val names = try { client.listModelNames() } catch (e: Exception) { return null }
        // Fastest model for the text-only punctuation pass: newest stable flash-lite, if this key has one.
        prefs.liteModel = rank(names).firstOrNull { val l = it.lowercase(); l.contains("lite") && !l.contains("preview") && !l.contains("exp") } ?: ""
        val candidates = rank(names).filter { it !in exclude }.take(8)
        for (m in candidates) {
            try {
                client.testModel(m)
                save(prefs, m)
                return m
            } catch (e: GeminiClient.GeminiException) {
                // Busy right now but available on the free tier: still a good choice.
                if (e.code == 429 && !e.modelUnusable) { save(prefs, m); return m }
                if (e.code == -1) return null // no internet: keep what we have
            } catch (_: Exception) {}
        }
        return null
    }

    fun needsCheck(prefs: Prefs) =
        prefs.autoModelEnabled && prefs.apiKey.isNotBlank() &&
            (prefs.autoModel.isBlank() || !prefs.liteChecked || System.currentTimeMillis() - prefs.autoModelCheckedAt > RECHECK_MS)

    private fun save(prefs: Prefs, model: String) {
        prefs.autoModel = model
        prefs.autoModelCheckedAt = System.currentTimeMillis()
    }

    private val excluded = listOf(
        "tts", "image", "live", "audio", "embedding", "embed", "veo", "imagen", "learnlm", "gemma",
        "robotics", "computer", "native", "dialog", "aqa", "vision", "thinking-exp", "transcribe"
    )

    /** Best candidates first: stable flash (newest), then flash-lite, then previews. */
    fun rank(names: List<String>, includeAll: Boolean = false): List<String> {
        val usable = names.filter { n ->
            val l = n.lowercase()
            l.startsWith("gemini") && excluded.none { l.contains(it) } && (includeAll || l.contains("flash"))
        }
        fun version(n: String): Double =
            Regex("""gemini-(\d+(?:\.\d+)?)""").find(n)?.groupValues?.get(1)?.toDoubleOrNull() ?: 0.0
        fun tier(n: String): Int {
            val l = n.lowercase()
            val preview = l.contains("preview") || l.contains("exp")
            val lite = l.contains("lite")
            val flash = l.contains("flash")
            return when {
                flash && !lite && !preview && !l.contains("latest") -> 0
                l == "gemini-flash-latest" -> 1
                flash && lite && !preview -> 2
                flash && !preview -> 3
                flash -> 4
                else -> 5
            }
        }
        return usable.distinct().sortedWith(
            compareBy<String> { tier(it) }
                .thenByDescending { version(it) }
                .thenBy { Regex("""-\d{3}$""").containsMatchIn(it) } // prefer the plain name over dated ones
                .thenBy { it.length }
        )
    }
}

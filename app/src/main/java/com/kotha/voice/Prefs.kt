package com.kotha.voice

import android.content.Context
import android.content.SharedPreferences

/** All app settings, stored only on the phone. */
class Prefs(context: Context) {
    val sp: SharedPreferences = context.getSharedPreferences("kotha", Context.MODE_PRIVATE)

    /** App display language: "" = not chosen yet, "bn" or "en". */
    var uiLang: String
        get() = sp.getString("ui_lang", "") ?: ""
        set(v) = sp.edit().putString("ui_lang", v).apply()

    var apiKey: String
        get() = sp.getString("api_key", "") ?: ""
        set(v) = sp.edit().putString("api_key", v.trim()).apply()

    var model: String
        get() = sp.getString("model", DEFAULT_MODEL)?.ifBlank { DEFAULT_MODEL } ?: DEFAULT_MODEL
        set(v) = sp.edit().putString("model", v.trim()).apply()

    /** true = clean up fillers and self-corrections, false = word for word. */
    var cleanMode: Boolean
        get() = sp.getBoolean("clean_mode", true)
        set(v) = sp.edit().putBoolean("clean_mode", v).apply()

    /** 0 = Bangla + English mixed, 1 = everything in Bangla script, 2 = English only. */
    var languageMode: Int
        get() = sp.getInt("lang_mode", 0)
        set(v) = sp.edit().putInt("lang_mode", v).apply()

    /** Bubble opacity when idle, 20..100 percent. */
    var bubbleAlpha: Int
        get() = sp.getInt("bubble_alpha", 20)
        set(v) = sp.edit().putInt("bubble_alpha", v.coerceIn(20, 100)).apply()

    /** Bubble diameter in dp, 40..68. */
    var bubbleSizeDp: Int
        get() = sp.getInt("bubble_size", 40)
        set(v) = sp.edit().putInt("bubble_size", v.coerceIn(40, 68)).apply()

    /** With auto-paste on: show the bubble only while a keyboard is open. */
    var keyboardOnly: Boolean
        get() = sp.getBoolean("keyboard_only", true)
        set(v) = sp.edit().putBoolean("keyboard_only", v).apply()

    /** Temporarily hidden from the notification. */
    var bubbleHidden: Boolean
        get() = sp.getBoolean("bubble_hidden", false)
        set(v) = sp.edit().putBoolean("bubble_hidden", v).apply()

    var posX: Int
        get() = sp.getInt("pos_x", Int.MIN_VALUE)
        set(v) = sp.edit().putInt("pos_x", v).apply()

    var posY: Int
        get() = sp.getInt("pos_y", Int.MIN_VALUE)
        set(v) = sp.edit().putInt("pos_y", v).apply()

    fun resetBubblePosition() {
        sp.edit().remove("pos_x").remove("pos_y").apply()
    }

    /** Models that rejected the "minimal thinking" setting, so we skip it next time (saves a round trip). */
    fun isNoThinking(model: String) = sp.getStringSet("no_thinking", emptySet())!!.contains(model)
    fun markNoThinking(model: String) {
        val s = HashSet(sp.getStringSet("no_thinking", emptySet())!!)
        s.add(model)
        sp.edit().putStringSet("no_thinking", s).apply()
    }

    /** Transcribe in the background while speaking, so ✓ is almost instant. */
    var liveMode: Boolean
        get() = sp.getBoolean("live_mode", true)
        set(v) = sp.edit().putBoolean("live_mode", v).apply()

    /** Live streaming: audio goes to Gemini while you speak, so the text is ready the moment you press ✓. */
    var streamEnabled: Boolean
        get() = sp.getBoolean("stream_enabled", false)
        set(v) = sp.edit().putBoolean("stream_enabled", v).apply()

    /** If streaming was refused (model/quota), skip it until this time and use the normal way. */
    var streamBlockedUntil: Long
        get() = sp.getLong("stream_blocked_until", 0L)
        set(v) = sp.edit().putLong("stream_blocked_until", v).apply()

    /** The server did not accept the optional "mode" setting once, so leave it out. */
    var streamNoMode: Boolean
        get() = sp.getBoolean("stream_no_mode", false)
        set(v) = sp.edit().putBoolean("stream_no_mode", v).apply()

    /** Short log of the last streaming session, for troubleshooting. */
    var streamLog: String
        get() = sp.getString("stream_log", "") ?: ""
        set(v) = sp.edit().putString("stream_log", v).apply()

    /** Start recording as soon as the Voxa keyboard opens. */
    var autoStart: Boolean
        get() = sp.getBoolean("auto_start", true)
        set(v) = sp.edit().putBoolean("auto_start", v).apply()

    /** Go back to Gboard after the text is typed. */
    var autoReturn: Boolean
        get() = sp.getBoolean("auto_return", true)
        set(v) = sp.edit().putBoolean("auto_return", v).apply()

    /** Slide the bubble to the edge and make it invisible after some idle time. */
    var autoHide: Boolean
        get() = sp.getBoolean("auto_hide", true)
        set(v) = sp.edit().putBoolean("auto_hide", v).apply()

    /** Seconds of no use before hiding, 3..30. */
    var autoHideSec: Int
        get() = sp.getInt("auto_hide_sec", 6)
        set(v) = sp.edit().putInt("auto_hide_sec", v.coerceIn(3, 30)).apply()

    /** How visible the little tab on the screen edge is while hidden, 15..80 percent. */
    var hiddenAlpha: Int
        get() = sp.getInt("peek_alpha", 25)
        set(v) = sp.edit().putInt("peek_alpha", v.coerceIn(15, 80)).apply()

    /** Let Voxa pick a free-tier model by itself. Off by default: the fixed default model is used. */
    var autoModelEnabled: Boolean
        get() = sp.getBoolean("auto_model", false)
        set(v) = sp.edit().putBoolean("auto_model", v).apply()

    /** The model found by the automatic check. */
    var autoModel: String
        get() = sp.getString("auto_model_name", "") ?: ""
        set(v) = sp.edit().putString("auto_model_name", v).apply()

    var autoModelCheckedAt: Long
        get() = sp.getLong("auto_model_at", 0L)
        set(v) = sp.edit().putLong("auto_model_at", v).apply()

    /** A lighter, faster model for the text-only punctuation pass ("" = use the main model). */
    var liteModel: String
        get() = sp.getString("lite_model", "") ?: ""
        set(v) = sp.edit().putString("lite_model", v).putBoolean("lite_checked", true).apply()
    val liteChecked: Boolean get() = sp.getBoolean("lite_checked", false)

    /** The model actually used for requests. */
    val effectiveModel: String
        get() = if (autoModelEnabled) autoModel.ifBlank { DEFAULT_MODEL } else model

    /** Set if the compressed (AAC) upload was ever rejected, so we fall back to WAV. */
    var aacBroken: Boolean
        get() = sp.getBoolean("aac_broken", false)
        set(v) = sp.edit().putBoolean("aac_broken", v).apply()

    // ---- usage stats (kept even if history is cleared)
    var statWords: Long
        get() = sp.getLong("stat_words", 0L)
        set(v) = sp.edit().putLong("stat_words", v).apply()
    var statSessions: Long
        get() = sp.getLong("stat_sessions", 0L)
        set(v) = sp.edit().putLong("stat_sessions", v).apply()
    var statSpeakMs: Long
        get() = sp.getLong("stat_speak_ms", 0L)
        set(v) = sp.edit().putLong("stat_speak_ms", v).apply()

    /** Stats start again from zero every 30 days. */
    fun refreshStatsPeriod() {
        val now = System.currentTimeMillis()
        val start = sp.getLong("stat_start", 0L)
        if (start == 0L) sp.edit().putLong("stat_start", now).apply()
        else if (now - start >= STATS_PERIOD_MS) sp.edit()
            .putLong("stat_words", 0L).putLong("stat_sessions", 0L).putLong("stat_speak_ms", 0L)
            .putLong("stat_start", now).apply()
    }

    /** Days left until the stats reset. */
    val statsDaysLeft: Int
        get() {
            val start = sp.getLong("stat_start", System.currentTimeMillis())
            val left = STATS_PERIOD_MS - (System.currentTimeMillis() - start)
            return ((left + 86_399_999L) / 86_400_000L).toInt().coerceIn(1, 30)
        }

    fun addStats(words: Int, speakMs: Long) {
        refreshStatsPeriod()
        sp.edit()
            .putLong("stat_words", statWords + words)
            .putLong("stat_sessions", statSessions + 1)
            .putLong("stat_speak_ms", statSpeakMs + speakMs)
            .apply()
    }

    companion object {
        private const val STATS_PERIOD_MS = 30L * 24 * 60 * 60 * 1000
        const val DEFAULT_MODEL = "gemini-3.5-flash-lite"
    }
}

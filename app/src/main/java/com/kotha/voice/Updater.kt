package com.kotha.voice

import android.content.Context
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL

/**
 * Checks the latest GitHub Release of the Voxa repo. If its version is newer than the installed app,
 * the app shows a full-screen update page and stops working until the new version is installed.
 *
 * To publish an update: create a Release whose tag is the version (e.g. "v5.4") and attach the APK as "Voxa.apk".
 */
object Updater {
    const val REPO = "cybermusa/voxa"
    private const val API = "https://api.github.com/repos/$REPO/releases/latest"
    const val FALLBACK_DOWNLOAD = "https://github.com/$REPO/releases/latest/download/Voxa.apk"

    data class Info(val version: String, val notes: String, val url: String)

    fun currentVersion(ctx: Context): String = try {
        ctx.packageManager.getPackageInfo(ctx.packageName, 0).versionName ?: "0"
    } catch (_: Exception) { "0" }

    /** "v5.10" > "v5.9"; compares number by number. */
    fun isNewer(latest: String, current: String): Boolean {
        fun parts(v: String) = v.trim().trimStart('v', 'V').split('.', '-', '_').map { p -> p.takeWhile { it.isDigit() }.toIntOrNull() ?: 0 }
        val a = parts(latest)
        val b = parts(current)
        for (i in 0 until maxOf(a.size, b.size)) {
            val x = a.getOrElse(i) { 0 }
            val y = b.getOrElse(i) { 0 }
            if (x != y) return x > y
        }
        return false
    }

    /** The last known newer release, without using the network. Null if the app is up to date. */
    fun pending(ctx: Context): Info? {
        val sp = Prefs(ctx).sp
        val v = sp.getString("upd_version", "") ?: ""
        if (v.isBlank() || !isNewer(v, currentVersion(ctx))) return null
        return Info(v, sp.getString("upd_notes", "") ?: "", sp.getString("upd_url", FALLBACK_DOWNLOAD) ?: FALLBACK_DOWNLOAD)
    }

    fun shouldCheck(ctx: Context, minGapMs: Long): Boolean =
        System.currentTimeMillis() - Prefs(ctx).sp.getLong("upd_checked", 0L) > minGapMs

    /** Asks GitHub for the latest release (call off the main thread). Returns the newer release, or null. */
    fun check(ctx: Context): Info? {
        val sp = Prefs(ctx).sp
        return try {
            val conn = (URL(API).openConnection() as HttpURLConnection).apply {
                connectTimeout = 10_000
                readTimeout = 10_000
                setRequestProperty("Accept", "application/vnd.github+json")
                setRequestProperty("User-Agent", "Voxa-Android")
            }
            val code = conn.responseCode
            if (code == 404) { // no release yet
                sp.edit().putString("upd_version", "").putLong("upd_checked", System.currentTimeMillis()).apply()
                return null
            }
            if (code !in 200..299) return pending(ctx)
            val json = JSONObject(conn.inputStream.bufferedReader().use { it.readText() })
            val tag = json.optString("tag_name").ifBlank { json.optString("name") }
            val notes = json.optString("body").trim()
            var url = FALLBACK_DOWNLOAD
            val assets = json.optJSONArray("assets")
            if (assets != null) for (i in 0 until assets.length()) {
                val a = assets.getJSONObject(i)
                if (a.optString("name").endsWith(".apk", true)) {
                    url = a.optString("browser_download_url", url)
                    if (a.optString("name").equals("Voxa.apk", true)) break
                }
            }
            sp.edit()
                .putString("upd_version", tag)
                .putString("upd_notes", notes)
                .putString("upd_url", url)
                .putLong("upd_checked", System.currentTimeMillis())
                .apply()
            pending(ctx)
        } catch (_: Exception) {
            pending(ctx) // offline: keep whatever we knew
        }
    }

    /** Release notes as short plain lines (markdown symbols removed). */
    fun noteLines(notes: String): List<String> = notes.lines()
        .filter { !it.trim().startsWith("#") } // headings like "## What's new"
        .map { it.trim().trimStart('#', '-', '*', '•', ' ').replace("**", "").replace("`", "").trim() }
        .filter { it.isNotBlank() }
        .take(8)
}

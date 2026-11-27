package com.kotha.voice

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/**
 * Past dictations, newest first, stored only on the phone.
 * A "pending" entry holds the raw recording of a dictation that could not be sent (no internet),
 * so it can be retried later from the History screen.
 */
object History {

    data class Entry(
        val id: Long,
        val time: Long,
        val text: String,
        val speakMs: Long,
        val pending: Boolean,
        val error: String = ""
    )

    private const val MAX = 200
    private val lock = Any()

    private fun file(ctx: Context) = File(ctx.filesDir, "history.json")
    private fun audioFile(ctx: Context, id: Long) = File(File(ctx.filesDir, "pending").apply { mkdirs() }, "$id.pcm")

    fun all(ctx: Context): List<Entry> = synchronized(lock) {
        val f = file(ctx)
        if (!f.exists()) return emptyList()
        return try {
            val arr = JSONArray(f.readText())
            (0 until arr.length()).map { i ->
                val o = arr.getJSONObject(i)
                Entry(o.getLong("id"), o.getLong("time"), o.optString("text"), o.optLong("ms"),
                    o.optBoolean("pending"), o.optString("error"))
            }
        } catch (_: Exception) { emptyList() }
    }

    private fun write(ctx: Context, list: List<Entry>) {
        val arr = JSONArray()
        list.take(MAX).forEach { e ->
            arr.put(JSONObject().put("id", e.id).put("time", e.time).put("text", e.text)
                .put("ms", e.speakMs).put("pending", e.pending).put("error", e.error))
        }
        file(ctx).writeText(arr.toString())
        // remove audio of entries that fell off the list
        val keep = list.take(MAX).filter { it.pending }.map { "${it.id}.pcm" }.toSet()
        File(ctx.filesDir, "pending").listFiles()?.forEach { if (it.name !in keep) it.delete() }
    }

    fun add(ctx: Context, text: String, speakMs: Long) = synchronized(lock) {
        val now = System.currentTimeMillis()
        write(ctx, listOf(Entry(now, now, text, speakMs, false)) + all(ctx))
    }

    fun addPending(ctx: Context, audio: ByteArray, speakMs: Long, error: String) = synchronized(lock) {
        val now = System.currentTimeMillis()
        audioFile(ctx, now).writeBytes(audio)
        write(ctx, listOf(Entry(now, now, "", speakMs, true, error)) + all(ctx))
    }

    fun pendingAudio(ctx: Context, id: Long): ByteArray? = audioFile(ctx, id).takeIf { it.exists() }?.readBytes()

    fun resolve(ctx: Context, id: Long, text: String) = synchronized(lock) {
        write(ctx, all(ctx).map { if (it.id == id) it.copy(text = text, pending = false, error = "") else it })
        audioFile(ctx, id).delete()
    }

    fun delete(ctx: Context, id: Long) = synchronized(lock) {
        write(ctx, all(ctx).filter { it.id != id })
        audioFile(ctx, id).delete()
    }

    fun clear(ctx: Context) = synchronized(lock) {
        write(ctx, emptyList())
    }
}

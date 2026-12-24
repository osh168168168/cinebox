package com.cinebox.tv.data

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject

/** 播放进度 / 续播记录 */
class HistoryStore(context: Context) {

    private val prefs = context.applicationContext
        .getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    fun recordOf(url: String): PlayRecord? = read().firstOrNull { it.url == url }

    fun positionOf(url: String, durationMs: Long): Long {
        val record = recordOf(url) ?: return 0L
        // 看完的、或者离结尾太近的，从头开始
        if (record.positionMs < MIN_RESUME_MS) return 0L
        if (durationMs > 0 && record.positionMs > durationMs - TAIL_MS) return 0L
        return record.positionMs
    }

    fun save(url: String, title: String, positionMs: Long, durationMs: Long) {
        val list = read().toMutableList()
        list.removeAll { it.url == url }
        if (positionMs <= 0) {
            // 从头开始 / 已看完：删掉记录
            write(list)
            return
        }
        list.add(0, PlayRecord(url, title, positionMs, durationMs, System.currentTimeMillis()))
        write(list.take(MAX_RECORDS))
    }

    fun recent(limit: Int = 20): List<PlayRecord> = read().take(limit)

    fun clear() = prefs.edit().remove(KEY).apply()

    private fun read(): List<PlayRecord> {
        val raw = prefs.getString(KEY, null) ?: return emptyList()
        return runCatching {
            val arr = JSONArray(raw)
            (0 until arr.length()).map { i ->
                val o = arr.getJSONObject(i)
                PlayRecord(
                    url = o.getString("url"),
                    title = o.optString("title"),
                    positionMs = o.optLong("pos"),
                    durationMs = o.optLong("dur"),
                    updatedAt = o.optLong("ts")
                )
            }
        }.getOrDefault(emptyList())
    }

    private fun write(list: List<PlayRecord>) {
        val arr = JSONArray()
        list.forEach { r ->
            arr.put(
                JSONObject()
                    .put("url", r.url)
                    .put("title", r.title)
                    .put("pos", r.positionMs)
                    .put("dur", r.durationMs)
                    .put("ts", r.updatedAt)
            )
        }
        prefs.edit().putString(KEY, arr.toString()).apply()
    }

    companion object {
        private const val PREFS = "cinebox_history"
        private const val KEY = "records"
        private const val MAX_RECORDS = 100
        private const val MIN_RESUME_MS = 5_000L
        private const val TAIL_MS = 15_000L
    }
}

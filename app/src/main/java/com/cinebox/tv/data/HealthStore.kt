package com.cinebox.tv.data

import android.content.Context
import org.json.JSONObject

/**
 * 地址健康记录持久化：每个播放地址一条 okAt / failStreak / lastError。
 * 记录量上限做保护，避免清单里的临时地址把 prefs 撑爆。
 */
class HealthStore(context: Context) {

    private val prefs = context.applicationContext
        .getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    fun all(): Map<String, HealthRec> = runCatching {
        val raw = prefs.getString(KEY, null) ?: return emptyMap()
        val o = JSONObject(raw)
        val out = HashMap<String, HealthRec>(o.length())
        o.keys().forEach { url ->
            val item = o.optJSONObject(url) ?: return@forEach
            out[url] = HealthRec(
                okAt = item.optLong("okAt", 0L),
                failStreak = item.optInt("fail", 0),
                lastError = item.optString("err", "")
            )
        }
        out
    }.getOrDefault(emptyMap())

    fun get(url: String): HealthRec? = all()[url]

    fun markOk(url: String, now: Long = System.currentTimeMillis()) {
        update(url) { HealthRec(okAt = now, failStreak = 0, lastError = "") }
    }

    fun markFail(url: String, error: String) {
        update(url) { old ->
            val rec = old ?: HealthRec()
            rec.copy(failStreak = rec.failStreak + 1, lastError = error.take(120))
        }
    }

    /** 探测成功即恢复：把该地址的失败计数清零 */
    fun clearFail(url: String) {
        update(url) { (it ?: HealthRec()).copy(failStreak = 0, lastError = "") }
    }

    private fun update(url: String, block: (HealthRec?) -> HealthRec) {
        if (url.isBlank()) return
        val current = all().toMutableMap()
        current[url] = block(current[url])
        if (current.size > MAX_ENTRIES) {
            // 丢掉最久没成功、失败最多的记录
            val keep = current.entries
                .sortedWith(compareByDescending<Map.Entry<String, HealthRec>> { it.value.okAt }
                    .thenBy { it.value.failStreak })
                .take(MAX_ENTRIES)
            current.clear()
            keep.forEach { current[it.key] = it.value }
        }
        write(current)
    }

    fun replaceAll(map: Map<String, HealthRec>) = write(map)

    fun clear() = prefs.edit().remove(KEY).apply()

    private fun write(map: Map<String, HealthRec>) {
        runCatching {
            val o = JSONObject()
            map.forEach { (url, rec) ->
                o.put(
                    url,
                    JSONObject()
                        .put("okAt", rec.okAt)
                        .put("fail", rec.failStreak)
                        .put("err", rec.lastError)
                )
            }
            prefs.edit().putString(KEY, o.toString()).apply()
        }
    }

    companion object {
        private const val PREFS = "cinebox_health"
        private const val KEY = "records"
        private const val MAX_ENTRIES = 4000
    }
}

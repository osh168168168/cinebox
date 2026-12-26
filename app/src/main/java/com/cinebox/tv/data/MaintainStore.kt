package com.cinebox.tv.data

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject

/**
 * 源自动维护的状态仓库：
 *  - 开关、上游清单地址、自动抓到的频道（extras）、被判定暂不可用的频道（blocked）
 *  - 上次运行时间 / 结果 / 进度（中断可续）
 */
class MaintainStore(context: Context) {

    private val app = context.applicationContext
    private val prefs = app.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    /** 自动维护总开关 */
    var enabled: Boolean
        get() = prefs.getBoolean(KEY_ENABLED, true)
        set(value) = prefs.edit().putBoolean(KEY_ENABLED, value).apply()

    /** 上游清单地址（用户可增删），默认空 */
    var upstreams: List<String>
        get() = runCatching {
            val raw = prefs.getString(KEY_UPSTREAMS, null) ?: return emptyList()
            val arr = JSONArray(raw)
            (0 until arr.length()).mapNotNull { arr.optString(it, "").takeIf { s -> s.isNotBlank() } }
        }.getOrDefault(emptyList())
        set(value) {
            val arr = JSONArray()
            value.map { it.trim() }.filter { it.isNotEmpty() }.distinct().forEach { arr.put(it) }
            prefs.edit().putString(KEY_UPSTREAMS, arr.toString()).apply()
        }

    /** 上游清单是否已经初始化过（首次自动带入当前订阅源） */
    var upstreamSeeded: Boolean
        get() = prefs.getBoolean(KEY_SEEDED, false)
        set(value) = prefs.edit().putBoolean(KEY_SEEDED, value).apply()

    /** 自动抓来的频道 */
    fun extras(): List<Channel> = runCatching {
        val raw = prefs.getString(KEY_EXTRAS, null) ?: return emptyList()
        val arr = JSONArray(raw)
        (0 until arr.length()).mapNotNull { i -> arr.optJSONObject(i)?.let { toChannel(it) } }
    }.getOrDefault(emptyList())

    fun saveExtras(list: List<Channel>) {
        runCatching {
            val arr = JSONArray()
            list.take(MAX_EXTRAS).forEach { arr.put(fromChannel(it)) }
            prefs.edit().putString(KEY_EXTRAS, arr.toString()).apply()
        }
    }

    /** 被判为「暂不可用」的频道键（Maintenance.channelKey） */
    fun blocked(): MutableSet<String> = runCatching {
        val raw = prefs.getString(KEY_BLOCKED, null) ?: return mutableSetOf()
        val arr = JSONArray(raw)
        (0 until arr.length()).mapNotNull { arr.optString(it, "").takeIf { s -> s.isNotBlank() } }
            .toMutableSet()
    }.getOrDefault(mutableSetOf())

    fun saveBlocked(keys: Set<String>) {
        val arr = JSONArray()
        keys.forEach { arr.put(it) }
        prefs.edit().putString(KEY_BLOCKED, arr.toString()).apply()
    }

    var lastRunAt: Long
        get() = prefs.getLong(KEY_LAST_RUN, 0L)
        set(value) = prefs.edit().putLong(KEY_LAST_RUN, value).apply()

    /** 0 未跑过 / 1 完整成功 / 2 部分成功 / 3 失败 */
    var lastResult: Int
        get() = prefs.getInt(KEY_LAST_RESULT, 0)
        set(value) = prefs.edit().putInt(KEY_LAST_RESULT, value).apply()

    var lastNote: String
        get() = prefs.getString(KEY_LAST_NOTE, "") ?: ""
        set(value) = prefs.edit().putString(KEY_LAST_NOTE, value.take(200)).apply()

    /** 已探测到的下标，中断后从这里续 */
    var progress: Int
        get() = prefs.getInt(KEY_PROGRESS, 0)
        set(value) = prefs.edit().putInt(KEY_PROGRESS, value).apply()

    var progressRunId: Long
        get() = prefs.getLong(KEY_PROGRESS_RUN, 0L)
        set(value) = prefs.edit().putLong(KEY_PROGRESS_RUN, value).apply()

    /** 系统不给后台跑（ROM 限制）时置位，界面要如实显示退化状态 */
    var degraded: Boolean
        get() = prefs.getBoolean(KEY_DEGRADED, false)
        set(value) = prefs.edit().putBoolean(KEY_DEGRADED, value).apply()

    var lastOkCount: Int
        get() = prefs.getInt(KEY_OK_COUNT, 0)
        set(value) = prefs.edit().putInt(KEY_OK_COUNT, value).apply()

    var lastDeadCount: Int
        get() = prefs.getInt(KEY_DEAD_COUNT, 0)
        set(value) = prefs.edit().putInt(KEY_DEAD_COUNT, value).apply()

    private fun fromChannel(ch: Channel): JSONObject = JSONObject()
        .put("name", ch.name)
        .put("url", ch.url)
        .put("logo", ch.logo ?: "")
        .put("group", ch.group ?: "")
        .put("urls", JSONArray(ch.allUrls))
        .put("urlLabels", JSONArray(ch.allLabels))

    private fun toChannel(o: JSONObject): Channel? {
        val name = o.optString("name", "")
        val url = o.optString("url", "")
        if (name.isBlank() || url.isBlank()) return null
        val urls = runCatching {
            val arr = o.optJSONArray("urls") ?: return@runCatching emptyList<String>()
            (0 until arr.length()).mapNotNull { arr.optString(it, "").takeIf { s -> s.isNotBlank() } }
        }.getOrDefault(emptyList())
        val labels = runCatching {
            val arr = o.optJSONArray("urlLabels") ?: return@runCatching emptyList<String>()
            (0 until arr.length()).map { arr.optString(it, "") }
        }.getOrDefault(emptyList())
        return Channel(
            name = name,
            url = url,
            logo = o.optString("logo", "").takeIf { it.isNotBlank() },
            group = o.optString("group", "").takeIf { it.isNotBlank() },
            urls = urls,
            urlLabels = labels,
            sourceName = Maintenance.EXTRA_SOURCE
        )
    }

    companion object {
        private const val PREFS = "cinebox_maintain"
        private const val KEY_ENABLED = "enabled"
        private const val KEY_UPSTREAMS = "upstreams"
        private const val KEY_SEEDED = "upstream_seeded"
        private const val KEY_EXTRAS = "extras"
        private const val KEY_BLOCKED = "blocked"
        private const val KEY_LAST_RUN = "last_run_at"
        private const val KEY_LAST_RESULT = "last_result"
        private const val KEY_LAST_NOTE = "last_note"
        private const val KEY_PROGRESS = "progress"
        private const val KEY_PROGRESS_RUN = "progress_run"
        private const val KEY_DEGRADED = "degraded"
        private const val KEY_OK_COUNT = "ok_count"
        private const val KEY_DEAD_COUNT = "dead_count"
        private const val MAX_EXTRAS = 1500
    }
}

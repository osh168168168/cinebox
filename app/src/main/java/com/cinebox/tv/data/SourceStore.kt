package com.cinebox.tv.data

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.util.UUID

/** 订阅源本地存储（SharedPreferences + JSON，无第三方依赖） */
class SourceStore(context: Context) {

    private val prefs = context.applicationContext
        .getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    fun all(): List<Source> {
        val raw = prefs.getString(KEY, null) ?: return emptyList()
        return runCatching {
            val arr = JSONArray(raw)
            (0 until arr.length()).map { i ->
                val o = arr.getJSONObject(i)
                Source(
                    id = o.getString("id"),
                    name = o.getString("name"),
                    url = o.getString("url")
                )
            }
        }.getOrDefault(emptyList())
    }

    fun add(name: String, url: String): Source {
        val fixedUrl = url.trim()
        val fixedName = name.trim().ifEmpty { defaultNameOf(fixedUrl) }
        val source = Source(id = UUID.randomUUID().toString(), name = fixedName, url = fixedUrl)
        save(all() + source)
        return source
    }

    fun remove(id: String) {
        save(all().filterNot { it.id == id })
    }

    fun rename(id: String, name: String) {
        save(all().map { if (it.id == id) it.copy(name = name.trim().ifEmpty { it.name }) else it })
    }

    fun containsUrl(url: String): Boolean = all().any { it.url == url.trim() }

    private fun save(list: List<Source>) {
        val arr = JSONArray()
        list.forEach { s ->
            arr.put(
                JSONObject()
                    .put("id", s.id)
                    .put("name", s.name)
                    .put("url", s.url)
            )
        }
        prefs.edit().putString(KEY, arr.toString()).apply()
    }

    private fun defaultNameOf(url: String): String {
        val host = runCatching { android.net.Uri.parse(url).host }.getOrNull()
        return host ?: "未命名源"
    }

    companion object {
        private const val PREFS = "cinebox_sources"
        private const val KEY = "sources"
    }
}

package com.cinebox.tv.data

import android.content.Context
import android.os.Handler
import android.os.Looper
import java.io.File
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.Executors

/**
 * 播放列表抓取 + 解析。
 * 很轻的缓存：每个源一份 m3u 文件，默认 6 小时内直接用缓存。
 */
object PlaylistRepository {

    private const val CACHE_TTL_MS = 6 * 60 * 60 * 1000L
    private const val MAX_BYTES = 16 * 1024 * 1024
    private const val UA = "CineBox/1.0 (Android TV; open source)"

    private val executor = Executors.newFixedThreadPool(3)
    private val main = Handler(Looper.getMainLooper())
    private val memory = HashMap<String, List<Channel>>()

    data class FetchResult(
        val channels: List<Channel>,
        val fromCache: Boolean,
        val error: String? = null
    )

    fun cached(sourceId: String): List<Channel>? = memory[sourceId]

    fun load(
        context: Context,
        source: Source,
        forceRefresh: Boolean,
        callback: (FetchResult) -> Unit
    ) {
        val memo = memory[source.id]
        val file = cacheFile(context, source.id)
        val fresh = !forceRefresh && file.exists() &&
            System.currentTimeMillis() - file.lastModified() < CACHE_TTL_MS

        if (memo != null && fresh) {
            callback(FetchResult(memo, true))
            return
        }
        if (fresh) {
            executor.execute {
                val text = runCatching { file.readText() }.getOrNull()
                val list = text?.let { M3uParser.parse(it, source.name) } ?: emptyList()
                if (list.isNotEmpty()) memory[source.id] = list
                main.post { callback(FetchResult(list, true)) }
            }
            return
        }

        executor.execute {
            try {
                val text = fetch(source.url)
                val list = M3uParser.parse(text, source.name)
                if (list.isEmpty()) {
                    // 可能整份就是一个 HLS 地址
                    val single = listOf(
                        Channel(
                            name = source.name,
                            url = source.url,
                            sourceName = source.name
                        )
                    )
                    memory[source.id] = single
                    main.post { callback(FetchResult(single, false)) }
                    return@execute
                }
                runCatching {
                    file.parentFile?.mkdirs()
                    file.writeText(text)
                }
                memory[source.id] = list
                main.post { callback(FetchResult(list, false)) }
            } catch (e: Exception) {
                val fallback = file.takeIf { it.exists() }
                    ?.let { runCatching { M3uParser.parse(it.readText(), source.name) }.getOrNull() }
                    .orEmpty()
                if (fallback.isNotEmpty()) memory[source.id] = fallback
                main.post {
                    callback(
                        FetchResult(
                            channels = fallback,
                            fromCache = fallback.isNotEmpty(),
                            error = e.message ?: "网络请求失败"
                        )
                    )
                }
            }
        }
    }

    /** 解析一份随手拿到的地址（例如手机分享过来的 m3u 链接） */
    fun preview(url: String, callback: (FetchResult) -> Unit) {
        executor.execute {
            try {
                val text = fetch(url)
                val list = M3uParser.parse(text)
                main.post { callback(FetchResult(list, false)) }
            } catch (e: Exception) {
                main.post { callback(FetchResult(emptyList(), false, e.message ?: "网络请求失败")) }
            }
        }
    }

    fun clearCache(context: Context) {
        memory.clear()
        runCatching { File(context.cacheDir, "playlists").deleteRecursively() }
    }

    fun evict(sourceId: String) {
        memory.remove(sourceId)
    }

    private fun cacheFile(context: Context, sourceId: String): File =
        File(File(context.cacheDir, "playlists"), "$sourceId.m3u")

    private fun fetch(url: String): String {
        var conn: HttpURLConnection? = null
        try {
            conn = (URL(url).openConnection() as HttpURLConnection).apply {
                connectTimeout = 15_000
                readTimeout = 20_000
                requestMethod = "GET"
                instanceFollowRedirects = true
                setRequestProperty("User-Agent", UA)
            }
            val code = conn.responseCode
            if (code !in 200..299) throw IOException("HTTP $code")

            val bytes = conn.inputStream.use { input ->
                val buffer = ByteArray(16 * 1024)
                val out = java.io.ByteArrayOutputStream()
                var total = 0
                while (true) {
                    val read = input.read(buffer)
                    if (read <= 0) break
                    total += read
                    if (total > MAX_BYTES) throw IOException("播放列表过大")
                    out.write(buffer, 0, read)
                }
                out.toByteArray()
            }
            return decode(bytes)
        } finally {
            conn?.disconnect()
        }
    }

    private fun decode(bytes: ByteArray): String {
        val utf8 = String(bytes, Charsets.UTF_8)
        if (utf8.contains('\uFFFD')) {
            return runCatching { String(bytes, charset("GBK")) }.getOrDefault(utf8)
        }
        return utf8
    }
}

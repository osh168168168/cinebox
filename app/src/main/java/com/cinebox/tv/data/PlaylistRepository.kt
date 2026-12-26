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
    private const val UA =
        "Mozilla/5.0 (Linux; Android 9; SmartTV) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/120.0 Safari/537.36"

    private val executor = Executors.newFixedThreadPool(3)
    private val main = Handler(Looper.getMainLooper())
    private val memory = HashMap<String, List<Channel>>()

    data class FetchResult(
        val channels: List<Channel>,
        val fromCache: Boolean,
        val error: String? = null
    )

    fun cached(sourceId: String): List<Channel>? = memory[sourceId]

    /**
     * 后台任务用：不联网，只拿本地已有的清单（内存 → 磁盘缓存）。
     * 自动维护探测的是「当前这份清单里的地址」，拿不到就本轮跳过。
     */
    fun cachedForWork(context: Context, source: Source): List<Channel> {
        memory[source.id]?.let { return it }
        val file = cacheFile(context, source.id)
        if (!file.exists()) return emptyList()
        return runCatching { M3uParser.parse(file.readText(), source.name) }.getOrDefault(emptyList())
            .also { if (it.isNotEmpty()) memory[source.id] = it }
    }

    /** 供自动维护抓上游清单用 */
    fun fetchText(url: String): String = fetch(url)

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

    private val RAW_RE =
        Regex("""^https?://raw\.githubusercontent\.com/([^/]+)/([^/]+)/([^/]+)/(.+)$""")
    private val JSD_RE =
        Regex("""^https?://(?:cdn\.jsdelivr\.net|fastly\.jsdelivr\.net)/gh/([^/]+)/([^/@]+)@([^/]+)/(.+)$""")
    private val GH_RAW_RE =
        Regex("""^https?://(?:www\.)?github\.com/([^/]+)/([^/]+)/raw/([^/]+)/(.+)$""")

    /**
     * GitHub / jsDelivr 这类地址在国内经常被拦，给同一个文件配几个镜像，
     * 前一个连不上就自动试下一个。只是同一份清单的代理，不是内置内容源。
     */
    private fun mirrorChain(url: String): List<String> {
        val chain = LinkedHashSet<String>()
        chain.add(url)

        fun addMirrors(owner: String, repo: String, branch: String, path: String) {
            val raw = "https://raw.githubusercontent.com/$owner/$repo/$branch/$path"
            chain.add("https://gh-proxy.com/$raw")
            chain.add("https://ghproxy.net/$raw")
            chain.add("https://cdn.jsdelivr.net/gh/$owner/$repo@$branch/$path")
            chain.add(raw)
        }

        RAW_RE.find(url)?.let {
            addMirrors(it.groupValues[1], it.groupValues[2], it.groupValues[3], it.groupValues[4])
        }
        JSD_RE.find(url)?.let {
            addMirrors(it.groupValues[1], it.groupValues[2], it.groupValues[3], it.groupValues[4])
        }
        GH_RAW_RE.find(url)?.let {
            addMirrors(it.groupValues[1], it.groupValues[2], it.groupValues[3], it.groupValues[4])
        }
        return chain.toList()
    }

    private fun fetch(url: String): String {
        var last: Exception? = null
        for (candidate in mirrorChain(url)) {
            try {
                return fetchOnce(candidate)
            } catch (e: Exception) {
                last = e
            }
        }
        val count = mirrorChain(url).size
        throw IOException(
            if (count > 1) "试了 $count 个地址都连不上（${last?.message ?: "无响应"}）"
            else (last?.message ?: "网络请求失败")
        )
    }

    private fun fetchOnce(url: String): String {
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

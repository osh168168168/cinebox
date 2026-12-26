package com.cinebox.tv

import android.content.Context
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL

/**
 * 应用内自更新：
 * 1. 读版本清单：所有源都取一遍，取 versionCode 最大的那个（不短路，
 *    任何一个源返回旧版本都不影响别的源）；失败必须给出具体原因
 * 2. 有新版本时下载 APK（CDN 直链优先），带进度与失败原因
 * 3. 交给系统安装器（最后一下"安装"必须用户点，Android 系统限制）
 *
 * 关于清单源的一条硬约束：CDN 短链（aka.doubaocdn.com/s/xxx）是**不可覆写**的静态快照，
 * 重新上传只会拿到新短链、旧短链内容永远不变。所以它只能当兜底，绝不能排在第一顺位——
 * 否则一旦它停在旧版本，"第一个成功就停"会让 App 永远以为已是最新。
 */
object UpdateChecker {

    /** 兜底快照：不可覆写，内容会慢慢变旧，只在前面的可变地址全挂时用 */
    const val CDN_SNAPSHOT = "https://aka.doubaocdn.com/s/R3mteOcRPN"

    private const val RAW =
        "https://raw.githubusercontent.com/osh168168168/cinebox/main/docs/version.json"

    private val JSDELIVR =
        "https://cdn.jsdelivr.net/gh/osh168168168/cinebox@main/docs/version.json"

    /** 清单源：可变地址优先（跟着仓库走，推一次就变），静态快照最后兜底 */
    private val SOURCES = listOf(
        Source("jsdelivr", JSDELIVR),
        Source("gh-proxy", "https://gh-proxy.com/$RAW"),
        Source("raw.github", RAW),
        Source("CDN快照", CDN_SNAPSHOT)
    )

    private data class Source(val label: String, val url: String) { override fun toString() = label }

    /** 单个源最多等 4 秒，整体预算 12 秒 */
    private const val PER_URL_TIMEOUT_MS = 4000
    private const val TOTAL_BUDGET_MS = 12000L

    data class Info(
        val versionCode: Int,
        val versionName: String,
        val apk: String,
        val notes: String
    )

    /**
     * 检查结果：无论成功失败都带着"试了几个地址、最后什么错"，
     * 界面据此如实显示，而不是只回落到当前版本号让人以为没有新版本。
     */
    data class Outcome(
        val info: Info? = null,
        /** 报出这个版本信息的源（如 jsdelivr），失败时为空 */
        val source: String = "",
        val tried: Int = 0,
        /** 成功取到清单的源数量（取最大值的依据） */
        val okCount: Int = 0,
        val lastError: String = "",
        val timedOut: Boolean = false
    ) {
        val ok: Boolean get() = info != null

        /** 给设置页的一句话说明 */
        fun describe(): String = when {
            info != null -> ""
            timedOut -> "版本服务器响应太慢（已试 $tried 个源，超过 12 秒）"
            tried == 0 -> "没有可用网络，检查更新失败"
            else -> "版本服务器连不上（网络受限）：已试 $tried 个源，最后错误 $lastError"
        }
    }

    fun currentCode(ctx: Context): Int = runCatching {
        ctx.packageManager.getPackageInfo(ctx.packageName, 0).versionCode
    }.getOrDefault(0)

    fun currentName(ctx: Context): String = runCatching {
        ctx.packageManager.getPackageInfo(ctx.packageName, 0).versionName ?: ""
    }.getOrDefault("")

    /** 兼容旧调用：只关心有没有拿到版本信息 */
    fun fetch(cb: (Info?) -> Unit) = fetchDetailed { cb(it.info) }

    /** 带原因的回调；后台线程执行，回调也在后台线程 */
    fun fetchDetailed(cb: (Outcome) -> Unit) {
        Thread {
            val started = System.currentTimeMillis()
            var tried = 0
            var okCount = 0
            var lastError = ""
            var timedOut = false
            var best: Info? = null
            var bestSource = ""
            for (src in SOURCES) {
                val elapsed = System.currentTimeMillis() - started
                val remaining = TOTAL_BUDGET_MS - elapsed
                if (remaining <= 500) {
                    // 预算用完就不再等，但已经拿到的最大值照样用
                    timedOut = true
                    break
                }
                tried++
                val got = runCatching {
                    parse(httpGet(src.url, minOf(PER_URL_TIMEOUT_MS.toLong(), remaining).toInt()))
                }
                val info = got.getOrNull()
                if (info != null && info.apk.isNotEmpty()) {
                    okCount++
                    // 关键：不短路。哪个源报的版本号大就用哪个，旧版本源不影响结果
                    val picked = pickBest(listOf(src.label to info), best?.let { listOf(bestSource to it) })
                    best = picked?.second
                    bestSource = picked?.first.orEmpty()
                } else {
                    lastError = got.exceptionOrNull()?.let { e -> src.label + " " + errorText(e) }
                        ?: (src.label + " 内容不是有效版本信息")
                }
            }
            if (best == null && System.currentTimeMillis() - started >= TOTAL_BUDGET_MS) {
                timedOut = true
            }
            cb(Outcome(best, bestSource, tried, okCount, lastError, timedOut))
        }.start()
    }

    /**
     * 在多个源的清单里挑 versionCode 最大的那个（纯函数，便于单测）。
     * 返回 null 表示没有任何可用结果；版本号相同时保留先出现的那个源。
     */
    fun pickBest(
        incoming: List<Pair<String, Info>>,
        current: List<Pair<String, Info>>?
    ): Pair<String, Info>? {
        val all = buildList {
            addAll(incoming)
            current?.let { addAll(it) }
        }.filter { it.second.apk.isNotEmpty() }
        if (all.isEmpty()) return null
        var best = all.first()
        for (item in all) {
            if (item.second.versionCode > best.second.versionCode) best = item
        }
        return best
    }

    private fun parse(text: String): Info? {
        val o = JSONObject(text)
        return Info(
            versionCode = o.optInt("versionCode", 0),
            versionName = o.optString("versionName", ""),
            apk = o.optString("apk", ""),
            notes = o.optString("notes", "")
        )
    }

    private fun httpGet(url: String, timeoutMs: Int = PER_URL_TIMEOUT_MS): String {
        val c = (URL(url).openConnection() as HttpURLConnection).apply {
            connectTimeout = timeoutMs
            readTimeout = timeoutMs
            instanceFollowRedirects = true
            setRequestProperty("User-Agent", UA)
            setRequestProperty("Cache-Control", "no-cache")
        }
        try {
            val code = c.responseCode
            if (code !in 200..299) error("HTTP $code")
            return c.inputStream.bufferedReader().use { it.readText() }
        } finally {
            c.disconnect()
        }
    }

    /**
     * 下载 APK：先按 info.apk（通常是 CDN 直链）下载，失败再走 GitHub 镜像。
     * onProgress 回传 0..100，服务端没给长度时回传 -1（界面显示"下载中"）。
     * onDone 第二个参数是失败原因，成功时为 null。
     *
     * 落盘位置见 [DownloadStore]：Android 10+ 直接写公共「下载」目录（显示为
     * 内部存储/Download/CineBox-vX.apk），用户可以用文件管理器自己打开安装。
     */
    fun download(
        ctx: Context,
        info: Info,
        onProgress: (Int) -> Unit,
        onDone: (DownloadStore.Apk?, String?) -> Unit
    ) {
        Thread {
            var out: DownloadStore.Apk? = null
            var lastError = ""
            val candidates = candidateUrls(info.apk)
            var tried = 0
            val fileName = fileNameFor(info)
            for (base in candidates) {
                tried++
                val result = runCatching { downloadFrom(ctx, base, fileName, onProgress) }
                out = result.getOrNull()
                if (out != null) break
                lastError = hostOf(base) + " " + errorText(
                    result.exceptionOrNull() ?: IllegalStateException("未知错误")
                )
            }
            if (out == null) {
                onDone(
                    null,
                    if (candidates.isEmpty()) "版本信息里没有下载地址"
                    else "已试 $tried 个地址，最后错误 $lastError"
                )
            } else {
                onDone(out, null)
            }
        }.start()
    }

    /** 文件名带版本号，方便在「下载」目录里一眼认出 */
    fun fileNameFor(info: Info): String {
        val v = info.versionName.trim().ifEmpty { info.versionCode.toString() }
            .replace(Regex("""[\\/:*?\"<>|]"""), "_")
        return "CineBox-v$v.apk"
    }

    private fun candidateUrls(raw: String): List<String> {
        val list = mutableListOf<String>()
        if (raw.isNotBlank()) list.add(raw)
        if (raw.contains("github.com/") && raw.contains("/releases/download/")) {
            list.add("https://gh-proxy.com/$raw")
            list.add("https://ghproxy.net/$raw")
        }
        return list
    }

    private fun downloadFrom(
        ctx: Context,
        url: String,
        fileName: String,
        onProgress: (Int) -> Unit
    ): DownloadStore.Apk {
        val c = (URL(url).openConnection() as HttpURLConnection).apply {
            connectTimeout = 8000
            readTimeout = 15000
            instanceFollowRedirects = true
            setRequestProperty("User-Agent", UA)
        }
        try {
            val code = c.responseCode
            if (code !in 200..299) error("HTTP $code")
            val total = c.contentLength.toLong()
            return c.inputStream.use { input ->
                DownloadStore.save(ctx, fileName, input, total, onProgress)
            }
        } finally {
            c.disconnect()
        }
    }

    private fun hostOf(url: String): String = runCatching { URL(url).host }.getOrDefault("地址")

    /** 把异常翻成一句人话，顺带带上错误码 */
    private fun errorText(e: Throwable): String {
        val msg = e.message?.take(60)?.trim().orEmpty()
        val name = e.javaClass.simpleName
        return when {
            msg.contains("HTTP") -> msg
            msg.isNotEmpty() -> "$name($msg)"
            else -> name
        }
    }

    /**
     * 安装交给 ApkInstaller 处理（PackageInstaller Session，不依赖系统
     * application/vnd.android.package-archive 的 Activity）。
     */

    private const val UA =
        "Mozilla/5.0 (Linux; Android 9; TV) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/110.0 Safari/537.36"
}

package com.cinebox.tv

import android.content.Context
import android.content.Intent
import androidx.core.content.FileProvider
import org.json.JSONObject
import java.io.File
import java.net.HttpURLConnection
import java.net.URL

/**
 * 应用内自更新：
 * 1. 从仓库 docs/version.json 读最新版本（多镜像轮询，避开 GitHub 直连不稳）
 * 2. 有新版本时下载 APK 到 cache
 * 3. 交给系统安装器（最后一下"安装"必须用户点，Android 系统限制）
 */
object UpdateChecker {

    private const val RAW =
        "https://raw.githubusercontent.com/osh168168168/cinebox/main/docs/version.json"

    private val MIRRORS = listOf(
        RAW,
        "https://gh-proxy.com/$RAW",
        "https://ghproxy.net/$RAW"
    )

    data class Info(
        val versionCode: Int,
        val versionName: String,
        val apk: String,
        val notes: String
    )

    fun currentCode(ctx: Context): Int = runCatching {
        ctx.packageManager.getPackageInfo(ctx.packageName, 0).versionCode
    }.getOrDefault(0)

    fun currentName(ctx: Context): String = runCatching {
        ctx.packageManager.getPackageInfo(ctx.packageName, 0).versionName ?: ""
    }.getOrDefault("")

    /** 后台拉版本信息；无网/失败回调 null */
    fun fetch(cb: (Info?) -> Unit) {
        Thread {
            var result: Info? = null
            for (url in MIRRORS) {
                result = runCatching { parse(httpGet(url)) }.getOrNull()
                if (result != null && result.apk.isNotEmpty()) break
            }
            cb(result)
        }.start()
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

    private fun httpGet(url: String): String {
        val c = (URL(url).openConnection() as HttpURLConnection).apply {
            connectTimeout = 8000
            readTimeout = 8000
            instanceFollowRedirects = true
            setRequestProperty("User-Agent", UA)
            setRequestProperty("Cache-Control", "no-cache")
        }
        try {
            if (c.responseCode !in 200..299) error("http ${c.responseCode}")
            return c.inputStream.bufferedReader().use { it.readText() }
        } finally {
            c.disconnect()
        }
    }

    /** 下载 APK，回调 0..100，完成回传文件 */
    fun download(ctx: Context, info: Info, onProgress: (Int) -> Unit, onDone: (File?) -> Unit) {
        Thread {
            var out: File? = null
            for (base in candidateUrls(info.apk)) {
                out = runCatching { downloadFrom(ctx, base, onProgress) }.getOrNull()
                if (out != null) break
            }
            onDone(out)
        }.start()
    }

    private fun candidateUrls(raw: String): List<String> {
        val list = mutableListOf(raw)
        if (raw.contains("github.com/") && raw.contains("/releases/download/")) {
            list.add("https://gh-proxy.com/$raw")
            list.add("https://ghproxy.net/$raw")
        }
        return list
    }

    private fun downloadFrom(ctx: Context, url: String, onProgress: (Int) -> Unit): File {
        val c = (URL(url).openConnection() as HttpURLConnection).apply {
            connectTimeout = 10000
            readTimeout = 15000
            instanceFollowRedirects = true
            setRequestProperty("User-Agent", UA)
        }
        try {
            if (c.responseCode !in 200..299) error("http ${c.responseCode}")
            val total = c.contentLength.toLong()
            val dir = File(ctx.cacheDir, "update")
            if (dir.exists()) dir.listFiles()?.forEach { it.delete() }
            dir.mkdirs()
            val out = File(dir, "cinebox-${System.currentTimeMillis()}.apk")
            c.inputStream.use { input ->
                out.outputStream().use { os ->
                    val buf = ByteArray(64 * 1024)
                    var read: Int
                    var sum = 0L
                    var last = -1
                    while (true) {
                        read = input.read(buf)
                        if (read <= 0) break
                        os.write(buf, 0, read)
                        sum += read
                        if (total > 0) {
                            val p = (sum * 100 / total).toInt()
                            if (p != last) {
                                last = p
                                onProgress(p)
                            }
                        }
                    }
                }
            }
            if (out.length() < 1024 * 100) error("apk 太小，可能下载失败")
            return out
        } finally {
            c.disconnect()
        }
    }

    /** 调起系统安装器 */
    fun install(ctx: Context, apk: File) {
        val uri = FileProvider.getUriForFile(ctx, "${ctx.packageName}.fileprovider", apk)
        val i = Intent(Intent.ACTION_VIEW).apply {
            setDataAndType(uri, "application/vnd.android.package-archive")
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        ctx.startActivity(i)
    }

    private const val UA =
        "Mozilla/5.0 (Linux; Android 9; TV) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/110.0 Safari/537.36"
}

package com.cinebox.tv.data

import java.net.HttpURLConnection
import java.net.URL

/**
 * 单个地址的连通性探测：只拉前 4KB，靠状态码 + 内容特征判断能不能播。
 * 判定口径见 [ProbeJudge]（与 tools/probe_live.py 一致）。
 */
object Prober {

    private const val UA =
        "Mozilla/5.0 (Linux; Android 9; SmartTV) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/120.0 Safari/537.36"

    private const val SNIFF_BYTES = 4096

    fun probe(url: String, timeoutMs: Int = 7000): ProbeJudge.Verdict {
        if (url.isBlank()) return ProbeJudge.Verdict(false, 0, "blank")
        var conn: HttpURLConnection? = null
        return try {
            conn = (URL(url).openConnection() as HttpURLConnection).apply {
                connectTimeout = timeoutMs
                readTimeout = timeoutMs
                instanceFollowRedirects = true
                requestMethod = "GET"
                setRequestProperty("User-Agent", UA)
                setRequestProperty("Range", "bytes=0-$SNIFF_BYTES")
                setRequestProperty("Accept", "*/*")
            }
            val code = conn.responseCode
            val ctype = conn.contentType
            val head = if (code in 200..299) {
                runCatching {
                    conn.inputStream.use { input ->
                        val buf = ByteArray(SNIFF_BYTES)
                        var total = 0
                        while (total < SNIFF_BYTES) {
                            val read = input.read(buf, total, SNIFF_BYTES - total)
                            if (read <= 0) break
                            total += read
                        }
                        buf.copyOf(total)
                    }
                }.getOrNull()
            } else {
                null
            }
            ProbeJudge.judge(code, ctype, head)
        } catch (e: Exception) {
            ProbeJudge.Verdict(false, 0, e.javaClass.simpleName + ": " + (e.message ?: ""))
        } finally {
            runCatching { conn?.disconnect() }
        }
    }
}

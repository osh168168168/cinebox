package com.cinebox.tv.data

/**
 * 探测结果判定（纯函数，便于单测）。
 *
 * 判定口径与 tools/probe_live.py 保持一致：
 *  HTTP 200 / 206，且返回内容看起来是 HLS / TS / 视频
 *  （#EXTM3U、#EXT-X、#EXTINF、TS 同步字节 0x47、或 content-type 命中 mpegurl/video/octet-stream/mp2t/dash/flv）。
 * 对「200 但返回空体」的情况保守判为可用（部分源不支持 Range 请求）。
 */
object ProbeJudge {

    data class Verdict(val ok: Boolean, val code: Int, val reason: String)

    private val HLS_MARKS = listOf("#EXTM3U", "#EXT-X", "#EXTINF")

    private val VIDEO_TYPES = listOf(
        "mpegurl", "video", "octet-stream", "mp2t", "dash", "flv", "mpeg"
    )

    fun judge(code: Int, contentType: String?, head: ByteArray?): Verdict {
        if (code != 200 && code != 206) {
            return Verdict(false, code, "http $code")
        }
        val body = head ?: ByteArray(0)
        val text = String(body, Charsets.UTF_8)
        val looksHls = HLS_MARKS.any { text.contains(it) }
        val looksTs = body.size >= 188 && body[0] == 0x47.toByte()
        val ctype = contentType?.lowercase().orEmpty()
        val looksVideo = VIDEO_TYPES.any { ctype.contains(it) }
        if (looksHls || looksTs || looksVideo) {
            return Verdict(true, code, "ok")
        }
        if (body.isEmpty()) {
            // 不支持 Range 或先 302 再拉流的源，保守判可用
            return Verdict(true, code, "ok(empty)")
        }
        return Verdict(false, code, "not-media")
    }
}

package com.cinebox.tv.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** 探测判定：与 tools/probe_live.py 口径一致 */
class ProbeJudgeTest {

    private fun bytes(s: String) = s.toByteArray(Charsets.UTF_8)

    @Test
    fun `200 且返回 m3u8 判可用`() {
        val v = ProbeJudge.judge(200, "application/vnd.apple.mpegurl", bytes("#EXTM3U\n#EXT-X-VERSION:3"))
        assertTrue(v.ok)
    }

    @Test
    fun `206 且返回 ts 同步字节判可用`() {
        val body = ByteArray(200) { 0 }
        body[0] = 0x47
        val v = ProbeJudge.judge(206, "video/mp2t", body)
        assertTrue(v.ok)
        val v2 = ProbeJudge.judge(206, null, body)
        assertTrue(v2.ok)
    }

    @Test
    fun `非 200 206 一律判失效`() {
        assertFalse(ProbeJudge.judge(404, "text/html", bytes("<html>")).ok)
        assertFalse(ProbeJudge.judge(403, null, null).ok)
        assertFalse(ProbeJudge.judge(500, "video/mp2t", ByteArray(4) { 0x47 }).ok)
    }

    @Test
    fun `200 但返回网页报错页判失效`() {
        val v = ProbeJudge.judge(200, "text/html", bytes("<html><body>404 Not Found</body></html>"))
        assertFalse(v.ok)
        assertEquals("not-media", v.reason)
    }

    @Test
    fun `200 空内容保守判可用`() {
        assertTrue(ProbeJudge.judge(200, "application/octet-stream", ByteArray(0)).ok)
        assertTrue(ProbeJudge.judge(200, null, null).ok)
    }

    @Test
    fun `content-type 命中视频类型即可用`() {
        assertTrue(ProbeJudge.judge(200, "video/mp4", bytes("\u0000\u0000\u0000\u0018ftyp")).ok)
    }
}

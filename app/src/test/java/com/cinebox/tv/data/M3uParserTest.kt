package com.cinebox.tv.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class M3uParserTest {

    @Test
    fun `parses standard extinf entries`() {
        val content = """
            #EXTM3U
            #EXTINF:-1 tvg-id="cctv1" tvg-logo="http://a/logo.png" group-title="央视",CCTV-1 综合
            http://example.com/cctv1.m3u8
            #EXTINF:-1 group-title="卫视",湖南卫视
            http://example.com/hunan.m3u8
        """.trimIndent()

        val list = M3uParser.parse(content, "示例源")
        assertEquals(2, list.size)
        assertEquals("CCTV-1 综合", list[0].name)
        assertEquals("央视", list[0].group)
        assertEquals("cctv1", list[0].tvgId)
        assertEquals("http://example.com/cctv1.m3u8", list[0].url)
        assertEquals("示例源", list[0].sourceName)
        assertEquals("卫视", list[1].group)
    }

    @Test
    fun `name with comma inside attributes is kept intact`() {
        val content = """
            #EXTM3U
            #EXTINF:-1 group-title="News, Sports",BBC World
            http://example.com/bbc.m3u8
        """.trimIndent()

        val list = M3uParser.parse(content)
        assertEquals(1, list.size)
        assertEquals("BBC World", list[0].name)
        assertEquals("News, Sports", list[0].group)
    }

    @Test
    fun `supports extgrp`() {
        val content = """
            #EXTM3U
            #EXTGRP:电影
            #EXTINF:5400,示例电影
            http://example.com/movie.mp4
        """.trimIndent()

        val list = M3uParser.parse(content)
        assertEquals("电影", list[0].group)
        assertEquals("5400", list[0].duration)
    }

    @Test
    fun `tolerates plain url list without extinf`() {
        val list = M3uParser.parse("http://example.com/a.m3u8\nhttp://example.com/b.mp4")
        assertEquals(2, list.size)
        assertEquals("a.m3u8", list[0].name)
    }

    @Test
    fun `hls media playlist is not exploded into segments`() {
        val content = """
            #EXTM3U
            #EXT-X-VERSION:3
            #EXT-X-TARGETDURATION:10
            #EXTINF:10.0,
            segment1.ts
            #EXTINF:10.0,
            segment2.ts
            #EXT-X-ENDLIST
        """.trimIndent()

        val list = M3uParser.parse(content)
        assertTrue(list.isEmpty())
    }

    @Test
    fun `same channel with several urls is merged into one entry`() {
        val content = """
            #EXTM3U
            #EXTINF:-1 group-title="地方台",海口新闻综合
            https://live2.hkbtv.cn/live/tv2501.m3u8
            #EXTINF:-1 group-title="地方台",海口新闻综合
            http://124.225.35.97:16080/live/tv2401.m3u8
            #EXTINF:-1 group-title="地方台",海口生活娱乐
            https://live2.hkbtv.cn/live/tv2502.m3u8
        """.trimIndent()

        val list = M3uParser.parse(content, "海南")
        assertEquals(2, list.size)
        assertEquals(2, list[0].allUrls.size)
        assertTrue(list[0].hasBackup)
        assertEquals("https://live2.hkbtv.cn/live/tv2501.m3u8", list[0].url)
        assertEquals(1, list[1].allUrls.size)
    }
}

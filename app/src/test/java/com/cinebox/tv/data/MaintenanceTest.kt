package com.cinebox.tv.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** 失效地址提升 / 剔除、可用性标记、上游清单归并 */
class MaintenanceTest {

    private val a = "http://a/x.m3u8"
    private val b = "http://b/x.m3u8"
    private val c = "http://c/x.m3u8"

    private fun ch(name: String, vararg urls: String) = Channel(
        name = name,
        url = urls.first(),
        urls = if (urls.size > 1) urls.toList() else emptyList()
    )

    @Test
    fun `连续失败达到阈值即剔除，可用地址提到最前`() {
        val health = mapOf(
            a to HealthRec(okAt = 0, failStreak = 3),
            b to HealthRec(okAt = 100, failStreak = 0),
            c to HealthRec(okAt = 50, failStreak = 0)
        )
        val ordered = Maintenance.orderUrls(listOf(a, c, b), health)
        assertEquals(listOf(b, c), ordered)
    }

    @Test
    fun `失败但未达阈值的地址保留，排在成功地址之后`() {
        val health = mapOf(
            a to HealthRec(okAt = 10, failStreak = 2),
            b to HealthRec(okAt = 99, failStreak = 0)
        )
        val ordered = Maintenance.orderUrls(listOf(a, b), health)
        assertEquals(listOf(b, a), ordered)
    }

    @Test
    fun `没有健康记录时保持原顺序`() {
        val ordered = Maintenance.orderUrls(listOf(a, b, c), emptyMap())
        assertEquals(listOf(a, b, c), ordered)
    }

    @Test
    fun `全部地址都失效时不清空，保留原样并标记不可用`() {
        val health = mapOf(
            a to HealthRec(failStreak = 3),
            b to HealthRec(failStreak = 5)
        )
        assertEquals(listOf(a, b), Maintenance.orderUrls(listOf(a, b), health))
        val ch = ch("央视一套", a, b)
        val applied = Maintenance.apply(listOf(ch), health)
        assertTrue(applied[0].unavailable)
        assertEquals(2, applied[0].allUrls.size)
    }

    @Test
    fun `blocked 集合强制标记不可用`() {
        val ch = ch("海南综合", a)
        val key = Maintenance.channelKey("海南综合")
        val applied = Maintenance.apply(listOf(ch), emptyMap(), setOf(key))
        assertTrue(applied[0].unavailable)
        assertFalse(Maintenance.apply(listOf(ch), emptyMap()).first().unavailable)
    }

    @Test
    fun `归并：同名频道只追加新地址，新频道标新`() {
        val base = listOf(ch("央视一套", a), ch("卫视A", b))
        val incoming = listOf(
            ch("CCTV-1", c),          // 显示名归一后与「央视一套」同一个频道
            ch("全新频道X", "http://x/1.m3u8")
        )
        val result = Maintenance.merge(base, incoming)
        assertEquals(3, result.channels.size)
        assertEquals(1, result.added)
        assertTrue(result.channels.any { it.name == "全新频道X" && it.isNew })
        val cctv = result.channels.first { it.name == "央视一套" }
        assertTrue(cctv.allUrls.contains(a))
    }

    @Test
    fun `归并：完全重复的清单不产生新增`() {
        val base = listOf(ch("央视一套", a))
        val result = Maintenance.merge(base, listOf(ch("央视一套", a)))
        assertEquals(1, result.channels.size)
        assertEquals(0, result.added)
        assertEquals(0, result.supplemented)
    }

    @Test
    fun `归并后可用地址按健康度重排`() {
        val base = listOf(ch("卫视B", a, b))
        val health = mapOf(
            a to HealthRec(okAt = 0, failStreak = 3),
            b to HealthRec(okAt = 200, failStreak = 0)
        )
        val applied = Maintenance.apply(base, health)
        assertEquals(b, applied[0].url)
        assertEquals(listOf(b), applied[0].allUrls)
        assertFalse(applied[0].unavailable)
    }
}

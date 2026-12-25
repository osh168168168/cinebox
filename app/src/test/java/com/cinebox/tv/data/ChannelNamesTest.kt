package com.cinebox.tv.data

import org.junit.Assert.assertEquals
import org.junit.Test

/** 分类与分段频道号：左侧分类和右侧频道严格一一对应，电视剧不混进电影/地方/海南 */
class ChannelNamesTest {

    private fun ch(name: String, group: String? = null) = Channel(name = name, url = "http://x/$name.m3u8", group = group)

    @Test
    fun `央视频道留在央视组，不被电影关键词拆走`() {
        assertEquals(ChannelNames.SEC_CCTV, ChannelNames.section(ch("央视六套 电影", "央视")))
        assertEquals(ChannelNames.SEC_CCTV, ChannelNames.section(ch("央视八套 电视剧", "央视")))
        assertEquals(ChannelNames.SEC_CCTV, ChannelNames.section(ch("CCTV-1", "央视")))
    }

    @Test
    fun `地方台里的电影频道归电影组`() {
        assertEquals(ChannelNames.SEC_MOVIE, ChannelNames.section(ch("苏州电影", "地方台")))
        assertEquals(ChannelNames.SEC_MOVIE, ChannelNames.section(ch("绍兴影院", "地方台")))
    }

    @Test
    fun `剧场电视剧条目归电视剧组，不混进电影地方海南分组`() {
        assertEquals(ChannelNames.SEC_DRAMA, ChannelNames.section(ch("央视怀旧剧场", "地方台")))
        assertEquals(ChannelNames.SEC_DRAMA, ChannelNames.section(ch("大宋提刑官电视剧", "地方台")))
        // 电视剧不进电影
        val drama = ch("白鹿原剧场", "地方台")
        assertEquals(ChannelNames.SEC_DRAMA, ChannelNames.section(drama))
        assertNotEquals(ChannelNames.SEC_MOVIE, ChannelNames.section(drama))
    }

    @Test
    fun `超清4K条目归超高清组`() {
        assertEquals(ChannelNames.SEC_ULTRA, ChannelNames.section(ch("苏州4K", "地方台")))
        assertEquals(ChannelNames.SEC_ULTRA, ChannelNames.section(ch("CCTV-1超清", "央视")))
    }

    @Test
    fun `海南本地台独立成海南地区组，不被卫视地方带走`() {
        assertEquals(ChannelNames.SEC_HAINAN, ChannelNames.section(ch("海南综合", "卫视")))
        assertEquals(ChannelNames.SEC_HAINAN, ChannelNames.section(ch("海口新闻", "地方台")))
        assertEquals(ChannelNames.SEC_HAINAN, ChannelNames.section(ch("三沙卫视", "卫视")))
    }

    @Test
    fun `卫视留在卫视组`() {
        assertEquals(ChannelNames.SEC_SAT, ChannelNames.section(ch("湖南卫视", "卫视")))
        assertEquals(ChannelNames.SEC_SAT, ChannelNames.section(ch("浙江卫视", "卫视")))
    }

    @Test
    fun `分段频道号：央视101起、卫视50起、电视剧301起、海南6002起`() {
        assertEquals(101, ChannelNames.channelNumber(ChannelNames.SEC_CCTV, 0))
        assertEquals(102, ChannelNames.channelNumber(ChannelNames.SEC_CCTV, 1))
        assertEquals(50, ChannelNames.channelNumber(ChannelNames.SEC_SAT, 0))
        assertEquals(52, ChannelNames.channelNumber(ChannelNames.SEC_SAT, 2))
        assertEquals(301, ChannelNames.channelNumber(ChannelNames.SEC_DRAMA, 0))
        assertEquals(306, ChannelNames.channelNumber(ChannelNames.SEC_DRAMA, 5))
        assertEquals(6002, ChannelNames.channelNumber(ChannelNames.SEC_HAINAN, 0))
    }

    @Test
    fun `少儿分组：group-title 与台名关键词都归入少儿，优先于电影剧场`() {
        assertEquals(ChannelNames.SEC_KIDS, ChannelNames.section(ch("喜羊羊与灰太狼", "少儿")))
        assertEquals(ChannelNames.SEC_KIDS, ChannelNames.section(ch("PBS Kids", "少儿")))
        assertEquals(ChannelNames.SEC_KIDS, ChannelNames.section(ch("卡酷少儿", null)))
        assertEquals(ChannelNames.SEC_KIDS, ChannelNames.section(ch("金鹰卡通", "地方台")))
        assertEquals(ChannelNames.SEC_KIDS, ChannelNames.section(ch("优漫卡通", "地方台")))
        assertEquals(ChannelNames.SEC_KIDS, ChannelNames.section(ch("福州少儿", "地方台")))
        // 少儿台不被电影/剧场关键词抢走
        val kids = ch("金鹰卡通", "地方台")
        assertEquals(ChannelNames.SEC_KIDS, ChannelNames.section(kids))
        assertNotEquals(ChannelNames.SEC_MOVIE, ChannelNames.section(kids))
        assertNotEquals(ChannelNames.SEC_DRAMA, ChannelNames.section(kids))
        // 央视组里的少儿频道仍留在央视
        assertEquals(ChannelNames.SEC_CCTV, ChannelNames.section(ch("央视十四套 少儿", "央视")))
    }

    @Test
    fun `少儿频道号 1001 起，排序在电影之后海南之前`() {
        assertEquals(1001, ChannelNames.channelNumber(ChannelNames.SEC_KIDS, 0))
        assertEquals(1002, ChannelNames.channelNumber(ChannelNames.SEC_KIDS, 1))
        assertTrue(ChannelNames.sectionRank(ChannelNames.SEC_MOVIE) <
            ChannelNames.sectionRank(ChannelNames.SEC_KIDS))
        assertTrue(ChannelNames.sectionRank(ChannelNames.SEC_KIDS) <
            ChannelNames.sectionRank(ChannelNames.SEC_HAINAN))
    }

    private fun assertTrue(v: Boolean) = org.junit.Assert.assertTrue(v)

    private fun assertNotEquals(expected: String, actual: String) {
        org.junit.Assert.assertNotEquals(expected, actual)
    }
}

package com.cinebox.tv.data

import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * 用仓库里真实的清单跑一遍「有订阅源」时会走到的纯逻辑路径：
 * 解析 -> 合并同频道 -> 分区统计 -> 显示名 -> 清晰度 -> 适配器排序。
 * 目的是在没有设备的情况下复现电视上的启动崩溃。
 */
class RealPlaylistReproTest {

    private fun listFile(name: String): File? {
        // 单元测试的工作目录是 app/，清单在仓库根的 docs/lists
        val candidates = listOf(
            File("../docs/lists/$name"),
            File("docs/lists/$name"),
            File("/home/user/Doubao/chats/38461897293834754/cinebox/docs/lists/$name")
        )
        return candidates.firstOrNull { it.exists() }
    }

    @Test
    fun `real cn-hn playlist goes through the whole loading path`() {
        val file = listFile("cn-hn.m3u")
        if (file == null) {
            println("找不到清单文件，跳过")
            return
        }
        val text = file.readText()

        var channels: List<Channel> = emptyList()
        try {
            channels = M3uParser.parse(text, "中国频道清单")
        } catch (t: Throwable) {
            throw AssertionError("解析阶段崩溃: ${t::class.java.name}: ${t.message}", t)
        }
        println("解析出 ${channels.size} 个条目")
        assertTrue(channels.isNotEmpty())

        // LibraryAdapter.submit 里的分组 + 排序
        try {
            val rows = ArrayList<Pair<String, Channel?>>()
            channels.groupBy { ChannelNames.section(it) }
                .entries
                .sortedBy { ChannelNames.sectionRank(it.key) }
                .forEach { (section, list) ->
                    rows.add(Pair(section, null))
                    list.sortedWith(
                        compareByDescending<Channel> { Quality.of(it).rank }
                            .thenBy { ChannelNames.display(it.name) }
                    ).forEach { rows.add(Pair(section, it)) }
                }
            println("适配器行数 ${rows.size}")

            // onBindViewHolder 里对每一行做的事
            rows.forEach { (section, ch) ->
                if (ch != null) {
                    ChannelNames.display(ch.name)
                    Quality.of(ch).label
                    ChannelNames.section(ch)
                    section.length
                }
            }
        } catch (t: Throwable) {
            throw AssertionError("渲染数据路径崩溃: ${t::class.java.name}: ${t.message}", t)
        }

        // MainActivity.renderSections 的统计
        try {
            val counts = LinkedHashMap<String, Int>()
            channels.forEach {
                val sec = ChannelNames.section(it)
                counts[sec] = (counts[sec] ?: 0) + 1
            }
            counts.keys.sortedBy { ChannelNames.sectionRank(it) }
            println("分区统计 $counts")
        } catch (t: Throwable) {
            throw AssertionError("分区统计崩溃: ${t::class.java.name}: ${t.message}", t)
        }

        // 播放器传参前的定位
        try {
            channels.forEach { ch ->
                channels.indexOfFirst { it.url == ch.url && it.name == ch.name }
            }
        } catch (t: Throwable) {
            throw AssertionError("定位当前台崩溃: ${t::class.java.name}: ${t.message}", t)
        }
    }

    @Test
    fun `real hn-mobile playlist goes through the whole loading path`() {
        val file = listFile("hn-mobile.m3u") ?: return
        val channels = try {
            M3uParser.parse(file.readText(), "海南移动")
        } catch (t: Throwable) {
            throw AssertionError("解析阶段崩溃: ${t::class.java.name}: ${t.message}", t)
        }
        println("hn-mobile 解析出 ${channels.size} 个条目")
        channels.forEach {
            ChannelNames.section(it)
            ChannelNames.display(it.name)
            Quality.of(it)
        }
    }
}

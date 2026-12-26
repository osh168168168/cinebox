package com.cinebox.tv.data

/**
 * 极简但仍能覆盖常见写法的 M3U / M3U8 解析器。
 *
 * 能处理：
 *  - 标准 M3U：[#EXTM3U] + [#EXTINF:时长 属性,名称] + 地址
 *  - #EXTGRP: 分组
 *  - 无 #EXTINF 的纯地址列表（当作一个条目，名称取地址末段）
 *  - HLS 媒体播放列表（#EXT-X-*）：整份文件视作一个可播地址
 */
object M3uParser {

    private val ATTR_REGEX = Regex("""([A-Za-z0-9_-]+)\s*=\s*"([^"]*)"""")

    fun parse(content: String, sourceName: String = ""): List<Channel> {
        val lines = content.split('\n').map { it.trim().trimEnd('\r') }.filter { it.isNotEmpty() }
        if (lines.isEmpty()) return emptyList()

        // HLS 媒体播放列表本身就是一个视频地址，不当成列表解析
        val isHlsMediaPlaylist = lines.any { it.startsWith("#EXT-X-TARGETDURATION") || it.startsWith("#EXT-X-STREAM-INF") }

        val out = ArrayList<Channel>()
        var name: String? = null
        var logo: String? = null
        var group: String? = null
        var tvgId: String? = null
        var duration: String? = null

        for (line in lines) {
            when {
                line.startsWith("#EXTM3U") -> Unit

                line.startsWith("#EXTINF:") -> {
                    val body = line.removePrefix("#EXTINF:").trim()
                    // 时长：到第一个空格或逗号为止；属性里即使有逗号也不会被误判
                    duration = body.takeWhile { it != ' ' && it != ',' }.trim().ifEmpty { null }
                    val attrs = parseAttributes(line)
                    tvgId = attrs["tvg-id"]
                    logo = attrs["tvg-logo"]
                    group = attrs["group-title"] ?: group
                    val title = nameOfExtinf(line)
                    name = title.ifEmpty { attrs["tvg-name"] }
                }

                line.startsWith("#EXTGRP:") -> group = line.removePrefix("#EXTGRP:").trim()

                line.startsWith("#") -> Unit

                else -> {
                    if (isHlsMediaPlaylist) continue
                    val resolvedName = name ?: guessName(line)
                    out.add(
                        Channel(
                            name = resolvedName,
                            url = line,
                            logo = logo,
                            group = group,
                            tvgId = tvgId,
                            duration = duration,
                            sourceName = sourceName,
                            // 保留每条地址自己的 EXTINF 名称（可能带 4K/1080p/HD 等画质标记）
                            urlLabels = listOf(resolvedName)
                        )
                    )
                    name = null
                    logo = null
                    tvgId = null
                    duration = null
                }
            }
        }
        return mergeSameChannel(out)
    }

    /**
     * 同一个频道在清单里出现多条时（常见于「一个台挂了几个源」），
     * 合并成一个条目，把后面的地址收进 [Channel.urls]，
     * 播放失败时 App 会自动换下一个地址。
     * 只合并直播条目（时长 -1 / 未标注），点播内容保持原样。
     */
    private fun mergeSameChannel(list: List<Channel>): List<Channel> {
        val merged = LinkedHashMap<String, Channel>()
        for (ch in list) {
            val live = ch.duration == null || ch.duration == "-1" || ch.duration == "0"
            if (!live) {
                merged["\u0000" + merged.size] = ch
                continue
            }
            val key = ChannelNames.key(ch.name) + "|" + ch.group.orEmpty()
            val exist = merged[key]
            if (exist == null) {
                merged[key] = ch.copy(urls = listOf(ch.url), urlLabels = ch.allLabels)
            } else if (exist.allUrls.none { it == ch.url }) {
                // 地址与标签必须同步追加，保证 urls 与 urlLabels 下标一一对应
                merged[key] = exist.copy(
                    urls = exist.allUrls + ch.url,
                    urlLabels = exist.allLabels + ch.allLabels.firstOrNull().orEmpty()
                )
            }
        }
        return merged.values.toList()
    }

    private fun parseAttributes(line: String): Map<String, String> {
        val map = HashMap<String, String>()
        ATTR_REGEX.findAll(line).forEach { m ->
            val key = m.groupValues[1].lowercase()
            if (key != "extinf") map[key] = m.groupValues[2]
        }
        return map
    }

    /** 取最后一个「不在引号里」的逗号之后的文本作为名称 */
    private fun nameOfExtinf(line: String): String {
        var inQuotes = false
        var lastComma = -1
        for (i in line.indices) {
            when (line[i]) {
                '"' -> inQuotes = !inQuotes
                ',' -> if (!inQuotes) lastComma = i
            }
        }
        return if (lastComma >= 0) line.substring(lastComma + 1).trim() else ""
    }

    private fun guessName(url: String): String {
        val path = url.substringBefore('?').trimEnd('/')
        val last = path.substringAfterLast('/')
        return last.ifEmpty { url }
    }
}

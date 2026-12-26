package com.cinebox.tv.data

/**
 * 从条目名称里推断清晰度。
 *
 * 公开 m3u 普遍只在名字里标注，例如：
 *   CCTV-1 HD (1080p)、Hunan TV (2160p)、某某台 (SD)
 * 这里只做展示与筛选，不改变播放行为。
 */
object Quality {

    enum class Level(val label: String, val rank: Int) {
        UHD("4K", 3),
        HD("HD", 2),
        SD("SD", 1),
        UNKNOWN("", 0)
    }

    private val RES_REGEX = Regex("""\((\d{3,4})p\)""", RegexOption.IGNORE_CASE)

    /** 地址路径里的分辨率标记，例如 1080p.m3u8、/720p/、2160p */
    private val URL_RES_REGEX = Regex("""(\d{3,4})p""", RegexOption.IGNORE_CASE)

    /** 地址路径里的独立画质词：4k / 2160 / 8k / hd / sd（避免匹配 hdmi、asd 等） */
    private val URL_TOKEN_REGEX =
        Regex("""(?:^|[^a-z0-9])(4k|2160|8k|hd|sd)(?:[^a-z0-9]|$)""", RegexOption.IGNORE_CASE)

    fun of(channel: Channel): Level = ofName(channel.name)

    fun ofName(name: String): Level {
        RES_REGEX.find(name)?.let { m ->
            val h = m.groupValues[1].toIntOrNull() ?: 0
            return when {
                h >= 2000 -> Level.UHD
                h >= 700 -> Level.HD
                h > 0 -> Level.SD
                else -> Level.UNKNOWN
            }
        }
        val n = name.uppercase()
        return when {
            n.contains("(SD)") || n.contains(" SD") || n.contains("标清") -> Level.SD
            n.contains("4K") || n.contains("2160") || n.contains("8K") ||
                n.contains("超清") || n.contains("超高清") -> Level.UHD
            n.contains("HD") || n.contains("高清") || n.contains("蓝光") ||
                n.contains("1080") || n.contains("720") -> Level.HD
            else -> Level.UNKNOWN
        }
    }

    /**
     * 单条播放地址的画质：优先看该地址的 EXTINF 名称，名称没标时再看 URL 路径。
     * 两者都没有就返回 [Level.UNKNOWN]，调用方应保持原顺序，不要硬排。
     */
    fun ofAddress(label: String?, url: String?): Level {
        val fromName = if (!label.isNullOrBlank()) ofName(label) else Level.UNKNOWN
        val fromUrl = ofUrl(url.orEmpty())
        return if (fromUrl.rank > fromName.rank) fromUrl else fromName
    }

    fun ofUrl(url: String): Level {
        if (url.isBlank()) return Level.UNKNOWN
        // 去掉 query / fragment，只看路径，避免参数里的无关数字干扰
        val path = url.substringBefore('?').substringBefore('#').lowercase()
        URL_RES_REGEX.find(path)?.let { m ->
            val h = m.groupValues[1].toIntOrNull() ?: 0
            return when {
                h >= 2000 -> Level.UHD
                h >= 700 -> Level.HD
                h > 0 -> Level.SD
                else -> Level.UNKNOWN
            }
        }
        return when {
            path.contains("2160") || path.contains("4k") || path.contains("8k") -> Level.UHD
            URL_TOKEN_REGEX.find(path)?.groupValues?.get(1)?.lowercase() == "hd" -> Level.HD
            URL_TOKEN_REGEX.find(path)?.groupValues?.get(1)?.lowercase() == "sd" -> Level.SD
            else -> Level.UNKNOWN
        }
    }

    /** 只看高清：4K 与 1080p/720p 都算 */
    fun isHd(channel: Channel): Boolean = of(channel).rank >= Level.HD.rank
}

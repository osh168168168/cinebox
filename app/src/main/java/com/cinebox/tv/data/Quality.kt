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
            n.contains("(SD)") || n.contains(" SD") -> Level.SD
            n.contains("4K") || n.contains("2160") -> Level.UHD
            n.contains("8K") -> Level.UHD
            n.contains("HD") -> Level.HD
            else -> Level.UNKNOWN
        }
    }

    /** 只看高清：4K 与 1080p/720p 都算 */
    fun isHd(channel: Channel): Boolean = of(channel).rank >= Level.HD.rank
}

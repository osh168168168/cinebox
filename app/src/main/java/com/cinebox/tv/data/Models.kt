package com.cinebox.tv.data

/**
 * 一个「订阅源」就是一个 M3U / M3U8 播放列表。
 * CineBox 不内置任何源，也不提供任何影视内容。
 */
data class Source(
    val id: String,
    val name: String,
    val url: String
)

/**
 * 播放列表里的一条内容（频道 / 影片 / 剧集）。
 *
 * @param duration 形如 "-1"（直播）或 "5400"（秒）
 */
data class Channel(
    val name: String,
    val url: String,
    val logo: String? = null,
    val group: String? = null,
    val tvgId: String? = null,
    val duration: String? = null,
    val sourceName: String = "",
    /** 同一个频道的备份地址：前一个放不出来就自动换下一个 */
    val urls: List<String> = emptyList()
) : java.io.Serializable {
    /** 可依次尝试的全部地址（第一个是主地址） */
    val allUrls: List<String>
        get() = if (urls.isEmpty()) listOf(url) else urls

    val hasBackup: Boolean
        get() = allUrls.size > 1
}

/** 续播记录 */
data class PlayRecord(
    val url: String,
    val title: String,
    val positionMs: Long,
    val durationMs: Long,
    val updatedAt: Long
) {
    val progress: Float
        get() = if (durationMs > 0) (positionMs.toFloat() / durationMs) else 0f
}

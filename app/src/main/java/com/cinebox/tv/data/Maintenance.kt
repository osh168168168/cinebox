package com.cinebox.tv.data

/** 单个地址的健康记录 */
data class HealthRec(
    val okAt: Long = 0L,
    val failStreak: Int = 0,
    val lastError: String = ""
) {
    val dead: Boolean get() = failStreak >= Maintenance.DEAD_STREAK
}

/**
 * 源自动维护的纯逻辑部分（不依赖 Android，便于单元测试）：
 *  - 失效地址排序 / 剔除
 *  - 频道可用性标记
 *  - 上游清单按频道名归并
 */
object Maintenance {

    /** 连续失败几次算「已失效」 */
    const val DEAD_STREAK = 3

    /** 自动抓到的频道来源标记，界面上也据此显示「新」 */
    const val EXTRA_SOURCE = "自动抓取"

    /** 频道归并用的归一化键：先把台名转成显示名，再去掉空格和大小写差异 */
    fun channelKey(name: String): String =
        ChannelNames.key(ChannelNames.display(name))
            .lowercase()
            .replace(" ", "")
            .replace("\u3000", "")

    /**
     * 按健康度排序地址：实测可用的排前面（最近成功的优先），
     * 达到失效阈值的剔掉；如果全都判失效则原样保留，避免把频道彻底清空。
     */
    fun orderUrls(urls: List<String>, health: Map<String, HealthRec>): List<String> {
        if (urls.size <= 1) return urls
        val alive = urls.filter { (health[it]?.failStreak ?: 0) < DEAD_STREAK }
        if (alive.isEmpty()) return urls
        // sortedWith 是稳定排序：没有记录的地址保持原来的先后顺序
        return alive.sortedWith(compareByDescending<String> { health[it]?.okAt ?: 0L })
    }

    /** 某个频道是否应该标成「暂不可用」 */
    fun isUnavailable(
        channel: Channel,
        health: Map<String, HealthRec>,
        blocked: Set<String>
    ): Boolean {
        if (channelKey(channel.name) in blocked) return true
        val urls = channel.allUrls
        return urls.isNotEmpty() && urls.all { (health[it]?.failStreak ?: 0) >= DEAD_STREAK }
    }

    /** 把健康数据应用到整个清单：重排地址 + 标记不可用 */
    fun apply(
        channels: List<Channel>,
        health: Map<String, HealthRec>,
        blocked: Set<String> = emptySet()
    ): List<Channel> = channels.map { channel ->
        val ordered = orderUrls(channel.allUrls, health)
        val unavailable = isUnavailable(channel, health, blocked)
        if (ordered == channel.allUrls && unavailable == channel.unavailable) {
            channel
        } else {
            channel.copy(
                url = ordered.firstOrNull() ?: channel.url,
                urls = ordered,
                unavailable = unavailable
            )
        }
    }

    data class MergeResult(
        val channels: List<Channel>,
        val added: Int,
        val supplemented: Int
    )

    /**
     * 把「上游清单」里抓到的频道归并进本地清单：
     *  - 同名频道已存在：只把没见过的新地址追加为备用地址（不覆盖用户现有主地址）
     *  - 同名频道不存在：追加为新频道，标 isNew
     * 顺序保持本地清单为主，新频道追加在末尾。
     */
    fun merge(base: List<Channel>, incoming: List<Channel>): MergeResult {
        if (incoming.isEmpty()) return MergeResult(base, 0, 0)
        val result = ArrayList<Channel>(base.size + incoming.size)
        val index = HashMap<String, Int>()
        base.forEach { ch ->
            index.putIfAbsent(channelKey(ch.name), result.size)
            result.add(ch)
        }
        var added = 0
        var supplemented = 0
        incoming.forEach { fresh ->
            if (fresh.url.isBlank()) return@forEach
            val key = channelKey(fresh.name)
            val at = index[key]
            if (at == null) {
                index[key] = result.size
                result.add(fresh.copy(isNew = true, unavailable = false))
                added++
            } else {
                val current = result[at]
                val known = current.allUrls.toSet()
                val extra = fresh.allUrls.filter { it !in known && it.isNotBlank() }
                if (extra.isNotEmpty()) {
                    result[at] = current.copy(urls = current.allUrls + extra)
                    supplemented++
                }
            }
        }
        return MergeResult(result, added, supplemented)
    }
}

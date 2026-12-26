package com.cinebox.tv.data

import android.content.Context

/**
 * 自动维护与界面/播放器之间的胶水层：
 *  - decorate：把自动抓到的频道 + 健康数据套到当前清单上
 *  - alternateFor：某台播不出来时，从池子里找一条没试过的地址
 *  - reportChannelFailure：整台失败时累加 failStreak 并标记「暂不可用」
 */
object MaintainService {

    /** 清单出站前统一过一遍：合并自动抓取的新频道、按健康度重排地址、标记不可用 */
    fun decorate(context: Context, base: List<Channel>): List<Channel> {
        val app = context.applicationContext
        val store = MaintainStore(app)
        if (!store.enabled) return base
        return runCatching {
            val merged = Maintenance.merge(base, store.extras()).channels
            Maintenance.apply(merged, HealthStore(app).all(), store.blocked())
        }.getOrDefault(base)
    }

    /** 同一台还有没有没试过的地址（来自自动抓取的上游清单） */
    fun alternateFor(context: Context, channelName: String, tried: Collection<String>): String? {
        val app = context.applicationContext
        val store = MaintainStore(app)
        val key = Maintenance.channelKey(channelName)
        val health = HealthStore(app).all()
        val candidates = store.extras()
            .filter { Maintenance.channelKey(it.name) == key }
            .flatMap { it.allUrls }
            .filter { it !in tried }
        if (candidates.isEmpty()) return null
        return candidates.sortedByDescending { health[it]?.okAt ?: 0L }.firstOrNull()
    }

    /** 整台所有地址都失败：逐条累加失败次数，并把频道标成暂不可用 */
    fun reportChannelFailure(context: Context, channelName: String, urls: Collection<String>) {
        val app = context.applicationContext
        val health = HealthStore(app)
        urls.filter { it.startsWith("http") }.forEach { health.markFail(it, "playback failed") }
        val store = MaintainStore(app)
        val blocked = store.blocked()
        blocked.add(Maintenance.channelKey(channelName))
        store.saveBlocked(blocked)
    }

    /** 播放成功：清掉失败计数，解除不可用标记 */
    fun reportChannelOk(context: Context, channelName: String, url: String) {
        val app = context.applicationContext
        runCatching {
            HealthStore(app).markOk(url)
            val store = MaintainStore(app)
            val blocked = store.blocked()
            if (blocked.remove(Maintenance.channelKey(channelName))) store.saveBlocked(blocked)
        }
    }

    /** 设置页显示的状态文案 */
    fun statusText(context: Context): String {
        val app = context.applicationContext
        val store = MaintainStore(app)
        if (!store.enabled) return "已关闭"
        val sb = StringBuilder()
        val last = store.lastRunAt
        if (last <= 0L) {
            sb.append("尚未运行过")
        } else {
            val fmt = java.text.SimpleDateFormat("MM-dd HH:mm", java.util.Locale.CHINA)
            sb.append("上次维护 ").append(fmt.format(java.util.Date(last)))
            if (store.lastResult == 1) {
                sb.append(" · 可用 ").append(store.lastOkCount)
                    .append(" / 失效 ").append(store.lastDeadCount)
            } else if (store.lastResult == 3) {
                sb.append(" · 失败")
            }
        }
        if (store.degraded) {
            sb.append("；系统限制后台定时，改为开电视时补做")
        }
        val extras = store.extras().size
        if (extras > 0) sb.append(" · 自动补充 ").append(extras).append(" 个频道")
        return sb.toString()
    }
}

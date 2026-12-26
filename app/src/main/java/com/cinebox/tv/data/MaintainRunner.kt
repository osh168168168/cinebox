package com.cinebox.tv.data

import android.content.Context
import java.util.concurrent.Callable
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicInteger

/**
 * 源自动维护的执行体（A + B + C）。
 *
 * 注意：这里所有网络动作都在调用线程上跑，调用方必须在后台线程/Worker 里调用。
 */
object MaintainRunner {

    private const val CONCURRENCY = 8
    private const val TIMEOUT_MS = 7000
    private const val MAX_URLS = 900

    @Volatile
    private var running = false

    fun isRunning(): Boolean = running

    data class Outcome(
        val ok: Boolean,
        val scanned: Int,
        val alive: Int,
        val dead: Int,
        val addedChannels: Int,
        val note: String
    )

    /**
     * 跑一轮：探测 → 落库健康记录 → 抓上游清单归并。
     * @param reason 触发来源（daily / launch / manual），只写进备注
     */
    fun run(context: Context, reason: String): Outcome {
        val app = context.applicationContext
        val store = MaintainStore(app)
        if (!store.enabled) {
            return Outcome(false, 0, 0, 0, 0, "自动维护已关闭")
        }
        if (running) return Outcome(false, 0, 0, 0, 0, "上一轮还在跑")
        running = true
        try {
            val settings = SettingsStore(app)
            val source = SourceStore(app).all()
                .firstOrNull { it.id == settings.lastSourceId }
                ?: SourceStore(app).all().firstOrNull()
                ?: return Outcome(false, 0, 0, 0, 0, "还没有订阅源")

            val channels = PlaylistRepository.cachedForWork(app, source)
            if (channels.isEmpty()) {
                return Outcome(false, 0, 0, 0, 0, "本地还没有可探测的清单")
            }

            val urls = LinkedHashSet<String>()
            channels.forEach { ch -> ch.allUrls.forEach { urls.add(it) } }
            val targets = urls.filter { it.startsWith("http") }.take(MAX_URLS)

            val health = HealthStore(app)
            val runId = System.currentTimeMillis()
            val resuming = store.progressRunId == runId
            var start = if (resuming) store.progress.coerceIn(0, targets.size) else 0
            if (!resuming) {
                store.progressRunId = runId
                store.progress = 0
            }

            val alive = AtomicInteger(0)
            val dead = AtomicInteger(0)
            val pool = Executors.newFixedThreadPool(CONCURRENCY)
            try {
                // 分批提交，每批结束写一次进度，进程被杀也能续上
                val batchSize = 40
                while (start < targets.size) {
                    val end = minOf(start + batchSize, targets.size)
                    val tasks = (start until end).map { i ->
                        Callable {
                            val url = targets[i]
                            val verdict = Prober.probe(url, TIMEOUT_MS)
                            if (verdict.ok) {
                                health.markOk(url)
                                alive.incrementAndGet()
                            } else {
                                health.markFail(url, verdict.reason)
                                dead.incrementAndGet()
                            }
                        }
                    }
                    pool.invokeAll(tasks)
                    start = end
                    store.progress = start
                    store.progressRunId = runId
                }
            } finally {
                pool.shutdownNow()
            }

            // B/C：抓上游清单归并（失败静默，不动本地已有清单）
            val merged = syncUpstreams(app, store, source.url)

            // 探测成功过的频道解除「暂不可用」标记
            val fresh = health.all()
            val blocked = store.blocked()
            val removed = blocked.filter { key ->
                channels.any { ch ->
                    Maintenance.channelKey(ch.name) == key && ch.allUrls.any { fresh[it]?.okAt ?: 0L > 0L }
                }
            }
            if (removed.isNotEmpty()) {
                removed.forEach { blocked.remove(it) }
                store.saveBlocked(blocked)
            }

            store.lastRunAt = System.currentTimeMillis()
            store.lastOkCount = alive.get()
            store.lastDeadCount = dead.get()
            store.progress = 0
            store.progressRunId = 0
            store.lastResult = 1
            val note = buildString {
                append("探测 ")
                append(targets.size)
                append(" 个地址：可用 ")
                append(alive.get())
                append(" / 失效 ")
                append(dead.get())
                if (merged.added > 0 || merged.supplemented > 0) {
                    append("；上游新增 ")
                    append(merged.added)
                    append(" 个频道、补充 ")
                    append(merged.supplemented)
                    append(" 个备用地址")
                }
                append("（")
                append(reason)
                append("）")
            }
            store.lastNote = note
            return Outcome(
                ok = true,
                scanned = targets.size,
                alive = alive.get(),
                dead = dead.get(),
                addedChannels = merged.added,
                note = note
            )
        } catch (t: Throwable) {
            store.lastRunAt = System.currentTimeMillis()
            store.lastResult = 3
            store.lastNote = "维护失败：${t.javaClass.simpleName}: ${t.message}"
            return Outcome(false, 0, 0, 0, 0, store.lastNote)
        } finally {
            running = false
        }
    }

    data class MergeSummary(val added: Int, val supplemented: Int)

    /** C：拉取用户配置的上游清单，按频道名归并进本地 extras */
    private fun syncUpstreams(context: Context, store: MaintainStore, fallbackUrl: String): MergeSummary {
        val upstreams = store.upstreams.ifEmpty { listOfNotNull(fallbackUrl.takeIf { it.isNotBlank() }) }
        if (upstreams.isEmpty()) return MergeSummary(0, 0)

        var extras = store.extras()
        var added = 0
        var supplemented = 0
        upstreams.forEach { url ->
            val text = runCatching { PlaylistRepository.fetchText(url) }.getOrNull() ?: return@forEach
            val parsed = runCatching { M3uParser.parse(text, Maintenance.EXTRA_SOURCE) }.getOrDefault(emptyList())
            if (parsed.isEmpty()) return@forEach
            val result = Maintenance.merge(extras, parsed.map { it.copy(isNew = false) })
            added += result.added
            supplemented += result.supplemented
            extras = result.channels
        }
        if (extras.isNotEmpty()) store.saveExtras(extras)
        return MergeSummary(added, supplemented)
    }
}

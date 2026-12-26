package com.cinebox.tv.data

import android.content.Context
import androidx.work.Constraints
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.NetworkType
import androidx.work.PeriodicWorkRequest
import androidx.work.WorkManager
import androidx.work.Worker
import androidx.work.WorkerParameters
import java.util.Calendar
import java.util.concurrent.TimeUnit

/** 播放中就不做探测，避免和播放抢带宽（PlayerActivity 进出维护这个标记） */
object PlaybackGuard {
    @Volatile
    var playing: Boolean = false
}

/**
 * 每日健康探测（A）。
 *
 * 优先用 WorkManager 排一个带「需要联网」约束的周期任务，错峰到凌晨 4 点左右；
 * 如果 ROM 把后台任务掐了（WorkManager 排不上或任务被系统压制），
 * 由 [MaintenanceScheduler] 置 degrade 标记，改由前台「启动/回前台补做」兜底。
 */
class ProbeWorker(appContext: Context, params: WorkerParameters) :
    Worker(appContext, params) {

    override fun doWork(): Result {
        if (!MaintainStore(applicationContext).enabled) return Result.success()
        if (PlaybackGuard.playing) {
            // 正在播放，稍后重试，不打断用户
            return Result.retry()
        }
        val outcome = runCatching { MaintainRunner.run(applicationContext, "daily") }
            .getOrElse {
                MaintainStore(applicationContext).lastResult = 3
                MaintainStore(applicationContext).lastNote = "维护失败：${it.javaClass.simpleName}"
                return Result.retry()
            }
        if (!outcome.ok && outcome.scanned == 0) {
            // 没清单 / 没网络之类的临时状况，让 WorkManager 退避重试
            return if (outcome.note.contains("还没有")) Result.success() else Result.retry()
        }
        return Result.success()
    }
}

/**
 * 维护任务调度。返回值表示「系统是否接受排队」，
 * false 时界面必须如实显示「后台受限，改为启动时补做」。
 */
object MaintenanceScheduler {

    private const val UNIQUE = "cinebox-daily-maintain"
    private const val TARGET_HOUR = 4

    /** 排一次 24 小时周期任务，并把首次延迟对齐到凌晨 4 点左右 */
    fun schedule(context: Context): Boolean {
        val app = context.applicationContext
        val store = MaintainStore(app)
        val ok = runCatching {
            val constraints = Constraints.Builder()
                .setRequiredNetworkType(NetworkType.CONNECTED)
                .build()
            val request = PeriodicWorkRequest.Builder(ProbeWorker::class.java, 24, TimeUnit.HOURS)
                .setConstraints(constraints)
                .setInitialDelay(minutesUntilTarget(), TimeUnit.MINUTES)
                .build()
            WorkManager.getInstance(app)
                .enqueueUniquePeriodicWork(UNIQUE, ExistingPeriodicWorkPolicy.REPLACE, request)
            true
        }.getOrDefault(false)
        store.degraded = !ok
        return ok
    }

    fun cancel(context: Context) {
        runCatching { WorkManager.getInstance(context.applicationContext).cancelUniqueWork(UNIQUE) }
    }

    /** 距下一个凌晨 4 点还有多少分钟 */
    fun minutesUntilTarget(now: Long = System.currentTimeMillis()): Long {
        val cal = Calendar.getInstance()
        cal.timeInMillis = now
        val target = Calendar.getInstance().apply {
            timeInMillis = now
            set(Calendar.HOUR_OF_DAY, TARGET_HOUR)
            set(Calendar.MINUTE, 0)
            set(Calendar.SECOND, 0)
            set(Calendar.MILLISECOND, 0)
        }
        if (target.timeInMillis <= now) target.add(Calendar.DAY_OF_YEAR, 1)
        return (target.timeInMillis - now) / 60_000L
    }

    /** 前台补做：距上次维护超过 24 小时就补一轮（失败不打扰用户，只记状态） */
    fun maybeRunFallback(context: Context, minGapMs: Long = 24 * 60 * 60 * 1000L): Boolean {
        val app = context.applicationContext
        val store = MaintainStore(app)
        if (!store.enabled) return false
        if (PlaybackGuard.playing) return false
        if (MaintainRunner.isRunning()) return false
        val now = System.currentTimeMillis()
        val last = store.lastRunAt
        if (last > 0L && now - last < minGapMs) return false
        Thread {
            runCatching { MaintainRunner.run(app, "launch") }
        }.apply { isDaemon = true }.start()
        return true
    }
}

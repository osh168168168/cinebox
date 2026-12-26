package com.cinebox.tv

import android.app.Activity
import android.app.PendingIntent
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInstaller
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.provider.Settings
import android.widget.Toast
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * 安装已下载的更新包。
 *
 * 重要（真机实测）：这台创维/酷开 ROM（8R145_A4E / Android 11）在
 * `IPackageInstaller.createSession` 层就把本包拉黑：
 *   java.lang.SecurityException: com.cinebox.tv has found in black list!
 * 也就是说「应用内会话安装」在本机被系统硬拒，不是权限问题、不是未知来源没开。
 * 因此本类的策略是：
 *
 *   1. 会话安装只当可选尝试，SecurityException 等一切异常一律吞掉并永久停用该路径，
 *      绝不允许它再把进程带崩（之前就是这里抛到顶层，弹了「上次运行出错了」）；
 *   2. 主路径 = 把包交给系统安装器 / 文件管理器：ACTION_INSTALL_PACKAGE →
 *      ACTION_VIEW(application/vnd.android.package-archive) → 枚举本机所有能处理该类型的
 *      Activity 逐个显式拉起（不猜包名）；
 *   3. 全都不行就回调界面，用大字把「包在哪、怎么手动装」摊在屏幕上，不靠 Toast。
 */
object ApkInstaller {

    const val ACTION_INSTALL_RESULT = "com.cinebox.tv.action.INSTALL_RESULT"

    private const val APK_MIME = "application/vnd.android.package-archive"
    private const val LOG_NAME = "install-last.txt"
    private const val PREF = "cinebox_install"
    private const val KEY_SESSION_BLOCKED = "session_blocked"

    /** 状态回调：由界面设置，内部已切主线程 */
    @Volatile
    private var listener: ((String) -> Unit)? = null

    /** 需要用户手动安装时的回调：路径 + 文件名 */
    @Volatile
    private var manualListener: ((String, String, String) -> Unit)? = null

    /** 等待「允许安装未知应用」授权后继续的包 */
    @Volatile
    private var pendingApk: DownloadStore.Apk? = null

    /** 最近一次要安装的包 */
    @Volatile
    var lastApk: DownloadStore.Apk? = null
        private set

    /** 是否已经收到系统会话结果（用于超时兜底） */
    @Volatile
    private var resultSeen = false

    // ---------------- 对外入口 ----------------

    fun install(
        activity: Activity,
        apk: DownloadStore.Apk,
        onState: (String) -> Unit,
        onManual: (path: String, fileName: String, reason: String) -> Unit
    ) {
        listener = onState
        manualListener = onManual
        lastApk = apk
        resultSeen = false
        // 先给一条可见反馈：无论后面走哪条路，用户都不会觉得"下载完没反应"
        report(activity, "安装包已下载到 ${apk.displayPath}，正在调起安装…")

        if (!sessionBlocked(activity)) {
            pendingApk = apk
            if (!canInstallUnknownApps(activity)) {
                report(activity, "需要在系统里允许「安装未知应用」，正在打开设置…")
                val opened = runCatching {
                    activity.startActivity(
                        Intent(
                            Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                            Uri.parse("package:${activity.packageName}")
                        )
                    )
                }.isSuccess
                if (opened) return
                // 没有这个设置页的电视，直接硬试一次，失败也不崩
            }
            pendingApk = null
            trySession(activity, apk)
            return
        }
        // 本机已被系统拉黑：直接走「交给系统/文件管理器」这条路
        openInstaller(activity, apk)
    }

    /** 从「允许安装未知应用」设置页返回时调用 */
    fun resumePending(
        activity: Activity,
        onState: (String) -> Unit,
        onManual: ((path: String, fileName: String, reason: String) -> Unit)? = null
    ) {
        listener = onState
        if (onManual != null) manualListener = onManual
        val apk = pendingApk ?: return
        if (!canInstallUnknownApps(activity)) {
            manual(activity, apk, "还没获得「安装未知应用」权限")
            return
        }
        pendingApk = null
        resultSeen = false
        if (sessionBlocked(activity)) openInstaller(activity, apk) else trySession(activity, apk)
    }

    fun detachListener() {
        listener = null
        manualListener = null
    }

    /** 供界面直接取用，方便手抄 */
    fun apkPath(): String = lastApk?.displayPath ?: "-"

    fun logLocation(ctx: Context): String =
        runCatching { File(ctx.filesDir, LOG_NAME).absolutePath }.getOrDefault("-")

    // ---------------- 会话安装（可选路径，异常一律吞掉） ----------------

    private fun canInstallUnknownApps(ctx: Context): Boolean =
        Build.VERSION.SDK_INT < Build.VERSION_CODES.O || ctx.packageManager.canRequestPackageInstalls()

    private fun sessionBlocked(ctx: Context): Boolean = runCatching {
        ctx.getSharedPreferences(PREF, Context.MODE_PRIVATE).getBoolean(KEY_SESSION_BLOCKED, false)
    }.getOrDefault(false)

    private fun markSessionBlocked(ctx: Context, reason: String) {
        runCatching {
            ctx.getSharedPreferences(PREF, Context.MODE_PRIVATE).edit()
                .putBoolean(KEY_SESSION_BLOCKED, true).apply()
        }
        writeLog(ctx, "session blocked forever: $reason")
    }

    private fun trySession(activity: Activity, apk: DownloadStore.Apk) {
        report(activity, "正在准备安装…")
        Thread {
            val installer = activity.packageManager.packageInstaller
            var sessionId = -1
            try {
                val params = PackageInstaller.SessionParams(
                    PackageInstaller.SessionParams.MODE_FULL_INSTALL
                )
                sessionId = installer.createSession(params)
                installer.openSession(sessionId).use { session ->
                    val src = apk.openStream(activity)
                        ?: throw IllegalStateException("安装包读不到：${apk.displayPath}")
                    src.use { input ->
                        session.openWrite("cinebox.apk", 0L, apk.size).use { out ->
                            input.copyTo(out, 64 * 1024)
                            out.flush()
                            session.fsync(out)
                        }
                    }
                    val callback = Intent(activity, InstallResultReceiver::class.java)
                        .setAction(ACTION_INSTALL_RESULT)
                    val flags = PendingIntent.FLAG_UPDATE_CURRENT or mutableFlag()
                    val pending = PendingIntent.getBroadcast(activity, sessionId, callback, flags)
                    session.commit(pending.intentSender)
                }
                writeLog(activity, "session committed: id=$sessionId apk=${apk.displayPath}")
                report(activity, "已提交安装，请在电视上点「安装」")
                watchdog(activity)
            } catch (t: Throwable) {
                if (sessionId >= 0) runCatching { installer.abandonSession(sessionId) }
                // 关键：这里绝不能往上抛。真机上 createSession 直接 SecurityException，
                // 抛出去就是用户看到的「上次运行出错了」崩溃窗。
                val isBlocked = t is SecurityException || t.cause is SecurityException ||
                    (t.message?.contains("black list", true) == true)
                if (isBlocked) {
                    // 已知的 ROM 限制：只记录，不写崩溃记录，避免下次启动又弹「上次运行出错了」
                    markSessionBlocked(activity, "${t.javaClass.simpleName}: ${t.message}")
                } else {
                    writeLog(activity, "session failed: ${t.javaClass.name}: ${t.message}")
                    val app = activity.applicationContext
                    if (app is android.app.Application) {
                        runCatching { CrashLog.save(app, Thread.currentThread(), t) }
                    }
                }
                // 降级：交给系统安装器/文件管理器
                android.os.Handler(android.os.Looper.getMainLooper()).post {
                    openInstaller(activity, apk)
                }
            }
        }.also { it.isDaemon = true }.start()
    }

    private fun mutableFlag(): Int =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) PendingIntent.FLAG_MUTABLE else 0

    /** 提交后的兜底：ROM 吞掉确认框或根本不回调时，25 秒后给出手动安装指引 */
    private fun watchdog(ctx: Context) {
        runCatching {
            android.os.Handler(android.os.Looper.getMainLooper()).postDelayed({
                if (resultSeen) return@postDelayed
                val apk = lastApk ?: return@postDelayed
                writeLog(ctx, "watchdog: no session result in 25s, path=${apk.displayPath}")
                manual(ctx, apk, "系统没有弹出安装界面")
            }, 25_000L)
        }
    }

    // ---------------- 主路径：交给系统安装器/文件管理器 ----------------

    /** 按顺序逐个尝试拉起安装界面，每个都单独 try/catch，全失败才落到手动指引 */
    private fun openInstaller(ctx: Context, apk: DownloadStore.Apk) {
        if (tryInstallPackageIntent(ctx, apk)) return
        if (tryViewIntent(ctx, apk)) return
        if (tryExplicitHandlers(ctx, apk)) return
        manual(ctx, apk, "系统没有可用的安装界面")
    }

    /** 1) ACTION_INSTALL_PACKAGE + content:// + 读权限 */
    private fun tryInstallPackageIntent(ctx: Context, apk: DownloadStore.Apk): Boolean = runCatching {
        val intent = Intent(Intent.ACTION_INSTALL_PACKAGE).apply {
            data = apk.uri
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        ctx.startActivity(intent)
        writeLog(ctx, "ACTION_INSTALL_PACKAGE dispatched")
        report(ctx, "已尝试调起安装界面；若没弹出，请用文件管理器手动安装")
        true
    }.getOrElse {
        writeLog(ctx, "ACTION_INSTALL_PACKAGE failed: ${it.javaClass.simpleName}: ${it.message}")
        false
    }

    /** 2) ACTION_VIEW + application/vnd.android.package-archive + content:// */
    private fun tryViewIntent(ctx: Context, apk: DownloadStore.Apk): Boolean = runCatching {
        val intent = Intent(Intent.ACTION_VIEW).apply {
            setDataAndType(apk.uri, APK_MIME)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        ctx.startActivity(intent)
        writeLog(ctx, "ACTION_VIEW dispatched")
        report(ctx, "已尝试调起安装界面；若没弹出，请用文件管理器手动安装")
        true
    }.getOrElse {
        writeLog(ctx, "ACTION_VIEW failed: ${it.javaClass.simpleName}: ${it.message}")
        false
    }

    /**
     * 3) 枚举本机所有能处理 apk 的 Activity，逐个显式拉起（不猜包名）。
     * 有些定制 ROM 只给自家安装器注册了隐式 Intent 之外的处理方式。
     * 每个候选先试 VIEW、再试 INSTALL_PACKAGE，都单独记日志。
     */
    private fun tryExplicitHandlers(ctx: Context, apk: DownloadStore.Apk): Boolean {
        val pm = ctx.packageManager
        val probes = listOf(
            Intent(Intent.ACTION_VIEW).setDataAndType(apk.uri, APK_MIME),
            Intent(Intent.ACTION_INSTALL_PACKAGE).setDataAndType(apk.uri, APK_MIME)
        )
        val targets = LinkedHashSet<ComponentName>()
        probes.forEach { probe ->
            runCatching {
                pm.queryIntentActivities(probe, 0).forEach { ri ->
                    val cn = ComponentName(ri.activityInfo.packageName, ri.activityInfo.name)
                    if (cn.packageName != ctx.packageName) targets.add(cn)
                }
            }
        }
        writeLog(ctx, "explicit candidates=${targets.size}: ${targets.joinToString { it.packageName }}")
        for (cn in targets) {
            if (startExplicit(ctx, cn, Intent.ACTION_VIEW, apk)) {
                writeLog(ctx, "explicit VIEW ok: ${cn.flattenToShortString()}")
                report(ctx, "已通过系统安装器打开；若没弹出，请用文件管理器手动安装")
                return true
            }
            if (startExplicit(ctx, cn, Intent.ACTION_INSTALL_PACKAGE, apk)) {
                writeLog(ctx, "explicit INSTALL_PACKAGE ok: ${cn.flattenToShortString()}")
                report(ctx, "已通过系统安装器打开；若没弹出，请用文件管理器手动安装")
                return true
            }
        }
        writeLog(ctx, "no explicit handler worked, candidates=${targets.size}")
        return false
    }

    private fun startExplicit(
        ctx: Context,
        cn: ComponentName,
        action: String,
        apk: DownloadStore.Apk
    ): Boolean = runCatching {
        ctx.startActivity(
            Intent(action).apply {
                component = cn
                setDataAndType(apk.uri, APK_MIME)
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
        )
        true
    }.getOrElse {
        writeLog(ctx, "explicit $action ${cn.flattenToShortString()} failed: ${it.javaClass.simpleName}: ${it.message}")
        false
    }

    // ---------------- 结果回调 ----------------

    /** 由 InstallResultReceiver 调用 */
    fun onSessionResult(ctx: Context, intent: Intent) {
        resultSeen = true
        val status = intent.getIntExtra(PackageInstaller.EXTRA_STATUS, PackageInstaller.STATUS_FAILURE)
        val message = intent.getStringExtra(PackageInstaller.EXTRA_STATUS_MESSAGE).orEmpty()
        writeLog(ctx, "result status=$status message=$message")
        when (status) {
            PackageInstaller.STATUS_PENDING_USER_ACTION -> {
                val confirm = extractConfirmIntent(intent)
                if (confirm == null) {
                    lastApk?.let { manual(ctx, it, "系统没有给出安装确认界面") }
                    return
                }
                confirm.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                val started = runCatching { ctx.startActivity(confirm) }.isSuccess
                if (started) {
                    report(ctx, "请在电视上点「安装」确认")
                } else {
                    lastApk?.let { openInstaller(ctx, it) }
                }
            }

            PackageInstaller.STATUS_SUCCESS -> {
                report(ctx, "安装完成")
                writeLog(ctx, "install success")
            }

            else -> {
                val name = statusName(status)
                writeLog(ctx, "install failed: $name($status) $message")
                lastApk?.let { openInstaller(ctx, it) }
            }
        }
    }

    private fun extractConfirmIntent(intent: Intent): Intent? = runCatching {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            intent.getParcelableExtra(Intent.EXTRA_INTENT, Intent::class.java)
        } else {
            @Suppress("DEPRECATION")
            intent.getParcelableExtra(Intent.EXTRA_INTENT) as? Intent
        }
    }.getOrNull()

    private fun statusName(status: Int): String = when (status) {
        PackageInstaller.STATUS_FAILURE -> "STATUS_FAILURE"
        PackageInstaller.STATUS_FAILURE_ABORTED -> "STATUS_FAILURE_ABORTED"
        PackageInstaller.STATUS_FAILURE_BLOCKED -> "STATUS_FAILURE_BLOCKED"
        PackageInstaller.STATUS_FAILURE_CONFLICT -> "STATUS_FAILURE_CONFLICT"
        PackageInstaller.STATUS_FAILURE_INCOMPATIBLE -> "STATUS_FAILURE_INCOMPATIBLE"
        PackageInstaller.STATUS_FAILURE_INVALID -> "STATUS_FAILURE_INVALID"
        PackageInstaller.STATUS_FAILURE_STORAGE -> "STATUS_FAILURE_STORAGE"
        else -> "STATUS_$status"
    }

    // ---------------- 兜底：大字指路 ----------------

    private fun manual(ctx: Context, apk: DownloadStore.Apk, reason: String) {
        writeLog(ctx, "manual fallback: $reason path=${apk.displayPath}")
        val cb = manualListener
        if (cb != null) {
            cb(apk.displayPath, apk.fileName, reason)
            return
        }
        report(ctx, "安装包已下载到 ${apk.displayPath}，请用文件管理器安装")
    }

    // ---------------- 状态/日志 ----------------

    private fun report(ctx: Context, text: String) {
        val cb = listener
        if (cb != null) {
            cb(text)
            return
        }
        runCatching {
            val app = ctx.applicationContext
            android.os.Handler(app.mainLooper).post {
                Toast.makeText(app, text, Toast.LENGTH_LONG).show()
            }
        }
    }

    private fun writeLog(ctx: Context, line: String) {
        runCatching {
            val stamp = SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.CHINA).format(Date())
            val entry = "[$stamp] $line\n"
            listOfNotNull(
                File(ctx.filesDir, LOG_NAME),
                runCatching { ctx.getExternalFilesDir(null)?.let { File(it, LOG_NAME) } }.getOrNull()
            ).forEach { f ->
                runCatching {
                    f.parentFile?.mkdirs()
                    f.appendText(entry)
                }
            }
        }
    }
}

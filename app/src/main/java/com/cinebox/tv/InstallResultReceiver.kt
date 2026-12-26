package com.cinebox.tv

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent

/** 接收 PackageInstaller 的 commit 回调（STATUS_PENDING_USER_ACTION / 成功 / 失败） */
class InstallResultReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != ApkInstaller.ACTION_INSTALL_RESULT) return
        runCatching { ApkInstaller.onSessionResult(context.applicationContext, intent) }
            .onFailure { t ->
                val app = context.applicationContext
                if (app is android.app.Application) {
                    runCatching { CrashLog.save(app, Thread.currentThread(), t) }
                }
            }
    }
}

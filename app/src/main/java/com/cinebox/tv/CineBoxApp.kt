package com.cinebox.tv

import android.app.Application
import android.util.Log
import java.io.File
import java.io.PrintWriter
import java.io.StringWriter
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

class CineBoxApp : Application() {

    override fun onCreate() {
        super.onCreate()
        instance = this
        installCrashHandler()
    }

    /**
     * 电视固件的 logcat 经常被限制，出问题时拿不到堆栈。
     * 这里把未捕获异常的完整堆栈落到文件，并在下次启动时显示出来。
     */
    private fun installCrashHandler() {
        val previous = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { thread, error ->
            runCatching { CrashLog.save(this, thread, error) }
            previous?.uncaughtException(thread, error)
        }
    }

    companion object {
        lateinit var instance: CineBoxApp
            private set
    }
}

/** 崩溃记录：同时写应用私有目录与外部目录，方便 adb 直接取 */
object CrashLog {

    private const val TAG = "CineBox"
    private const val FILE_NAME = "crash-last.txt"

    fun save(app: Application, thread: Thread?, error: Throwable) {
        val sw = StringWriter()
        PrintWriter(sw).use { error.printStackTrace(it) }
        val stamp = SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.CHINA).format(Date())
        val text = buildString {
            append("时间：").append(stamp).append('\\n')
            append("线程：").append(thread?.name ?: "-").append('\\n')
            append("异常：").append(error.javaClass.name).append('\\n')
            append("原因：").append(error.message ?: "-").append("\\n\\n")
            append(sw.toString())
        }
        Log.e(TAG, text)
        files(app).forEach { file ->
            runCatching {
                file.parentFile?.mkdirs()
                file.writeText(text)
            }
        }
    }

    /** 读取上次崩溃记录（没有则返回 null） */
    fun read(app: Application): String? = files(app)
        .asSequence()
        .mapNotNull { f -> runCatching { if (f.exists() && f.length() > 0) f.readText() else null }.getOrNull() }
        .firstOrNull()

    fun clear(app: Application) {
        files(app).forEach { runCatching { it.delete() } }
    }

    fun location(app: Application): String = files(app).first().absolutePath

    private fun files(app: Application) =
        listOfNotNull(
            File(app.filesDir, FILE_NAME),
            runCatching { app.getExternalFilesDir(null)?.let { File(it, FILE_NAME) } }.getOrNull()
        )
}

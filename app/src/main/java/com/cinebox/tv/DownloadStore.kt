package com.cinebox.tv

import android.content.ContentUris
import android.content.ContentValues
import android.content.Context
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import androidx.core.content.FileProvider
import java.io.File
import java.io.InputStream
import java.io.OutputStream

/**
 * 更新包落盘位置。
 *
 * 这台电视的 ROM 明确禁止本包走 PackageInstaller 会话（黑名单），所以安装包必须落到
 * 用户自己能找到、文件管理器能打开的地方：
 *
 *  - Android 10+：写公共「下载」目录，走 MediaStore。**不需要 MANAGE_EXTERNAL_STORAGE**，
 *    也不需要 WRITE_EXTERNAL_STORAGE（作用域存储下 insert 自己的文件即可）；
 *    最终显示为「内部存储/Download/CineBox-vX.apk」。
 *  - Android 9 及以下：退回应用外部目录 /update（同样无需敏感权限），用 FileProvider 共享。
 */
object DownloadStore {

    const val APK_MIME = "application/vnd.android.package-archive"

    data class Apk(
        /** 交给系统安装器的 URI：MediaStore content:// 或 FileProvider content:// */
        val uri: Uri,
        /** 给用户看的路径，如 内部存储/Download/CineBox-v1.9.5.apk */
        val displayPath: String,
        val fileName: String,
        val size: Long,
        /** 只有落到应用目录时才有真实 File（供会话安装读取） */
        val file: File?
    ) {
        fun openStream(ctx: Context): InputStream? {
            val f = file
            if (f != null && f.exists()) return runCatching { f.inputStream() }.getOrNull()
            return runCatching { ctx.contentResolver.openInputStream(uri) }.getOrNull()
        }
    }

    fun save(
        ctx: Context,
        fileName: String,
        input: InputStream,
        total: Long,
        onProgress: (Int) -> Unit
    ): Apk = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
        saveToPublicDownloads(ctx, fileName, input, total, onProgress)
    } else {
        saveToAppDir(ctx, fileName, input, total, onProgress)
    }

    // ---------------- Android 10+：公共下载目录（无需敏感权限） ----------------

    @Suppress("NewApi")
    private fun saveToPublicDownloads(
        ctx: Context,
        fileName: String,
        input: InputStream,
        total: Long,
        onProgress: (Int) -> Unit
    ): Apk {
        val resolver = ctx.contentResolver
        val collection = MediaStore.Downloads.EXTERNAL_CONTENT_URI
        // 先清掉同名旧包，避免 Download 里堆一串 CineBox-v1.9.5 (1).apk
        runCatching {
            resolver.query(
                collection,
                arrayOf(MediaStore.MediaColumns._ID),
                "${MediaStore.MediaColumns.DISPLAY_NAME}=?",
                arrayOf(fileName),
                null
            )?.use { c ->
                while (c.moveToNext()) {
                    val id = c.getLong(0)
                    runCatching {
                        resolver.delete(ContentUris.withAppendedId(collection, id), null, null)
                    }
                }
            }
        }

        val values = ContentValues().apply {
            put(MediaStore.MediaColumns.DISPLAY_NAME, fileName)
            put(MediaStore.MediaColumns.MIME_TYPE, APK_MIME)
            put(MediaStore.MediaColumns.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS)
            put(MediaStore.MediaColumns.IS_PENDING, 1)
        }
        val uri = resolver.insert(collection, values)
            ?: error("无法在 Download 目录创建文件（存储不可用）")
        val written = try {
            val out = resolver.openOutputStream(uri)
                ?: error("无法写入 Download 目录")
            out.use { copyWithProgress(input, it, total, onProgress) }
        } catch (t: Throwable) {
            runCatching { resolver.delete(uri, null, null) }
            throw t
        }
        // 落盘后再解除 pending，其他应用/文件管理器才看得到
        runCatching {
            val done = ContentValues().apply { put(MediaStore.MediaColumns.IS_PENDING, 0) }
            resolver.update(uri, done, null, null)
        }
        return Apk(
            uri = uri,
            displayPath = "内部存储/${Environment.DIRECTORY_DOWNLOADS}/$fileName",
            fileName = fileName,
            size = written,
            file = null
        )
    }

    // ---------------- Android 9 及以下：应用外部目录 ----------------

    private fun saveToAppDir(
        ctx: Context,
        fileName: String,
        input: InputStream,
        total: Long,
        onProgress: (Int) -> Unit
    ): Apk {
        val base = runCatching { ctx.getExternalFilesDir(null) }.getOrNull() ?: ctx.filesDir
        val dir = File(base, "update")
        runCatching { dir.listFiles()?.forEach { it.delete() } }
        dir.mkdirs()
        val out = File(dir, fileName)
        val written = out.outputStream().use { os -> copyWithProgress(input, os, total, onProgress) }
        if (written < 100 * 1024) error("包太小（$written 字节），可能没下完整")
        val uri = FileProvider.getUriForFile(ctx, "${ctx.packageName}.fileprovider", out)
        return Apk(
            uri = uri,
            displayPath = "内部存储/Android/data/${ctx.packageName}/files/update/$fileName",
            fileName = fileName,
            size = written,
            file = out
        )
    }

    private fun copyWithProgress(
        input: InputStream,
        out: OutputStream,
        total: Long,
        onProgress: (Int) -> Unit
    ): Long {
        val buf = ByteArray(64 * 1024)
        var sum = 0L
        var last = -2
        var reportedUnknown = false
        while (true) {
            val read = input.read(buf)
            if (read <= 0) break
            out.write(buf, 0, read)
            sum += read
            if (total > 0) {
                val p = (sum * 100 / total).toInt()
                if (p != last) {
                    last = p
                    onProgress(p)
                }
            } else if (!reportedUnknown) {
                reportedUnknown = true
                onProgress(-1)
            }
        }
        out.flush()
        return sum
    }
}

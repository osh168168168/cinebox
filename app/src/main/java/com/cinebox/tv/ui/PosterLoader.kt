package com.cinebox.tv.ui

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.os.Handler
import android.os.Looper
import android.util.LruCache
import android.widget.ImageView
import java.net.HttpURLConnection
import java.net.URL
import java.util.Collections
import java.util.concurrent.Executors

/**
 * 只为海报 / 台标服务的极简图片加载器。
 *
 * 刻意不引第三方图片库：不增加依赖面，也不把用户的播放地址拼给任何第三方。
 *  - 内存 LRU（上限 40MB），按显示宽度降采样
 *  - 4 线程下载，主线程回调
 *  - 用 ImageView.tag 校验，列表复用不会串图
 *  - 加载失败记下来，同一次运行内不再反复重试
 */
object PosterLoader {

    private const val MAX_BYTES = 40 * 1024 * 1024
    private const val UA = "CineBox/1.0 (Android TV)"

    private val cache = object : LruCache<String, Bitmap>(MAX_BYTES) {
        override fun sizeOf(key: String, value: Bitmap): Int = value.byteCount
    }
    private val pool = Executors.newFixedThreadPool(4)
    private val main = Handler(Looper.getMainLooper())
    private val failed: MutableSet<String> = Collections.synchronizedSet(HashSet())

    fun load(view: ImageView, url: String?, targetWidthPx: Int) {
        view.tag = url
        view.setImageDrawable(null)
        if (url.isNullOrBlank()) return

        synchronized(cache) { cache.get(url) }?.let {
            if (view.tag == url) view.setImageBitmap(it)
            return
        }
        if (failed.contains(url)) return

        pool.execute {
            val bmp = download(url, targetWidthPx)
            if (bmp == null) {
                failed.add(url)
                return@execute
            }
            synchronized(cache) { cache.put(url, bmp) }
            main.post { if (view.tag == url) view.setImageBitmap(bmp) }
        }
    }

    /** 同一个地址是否已经确认取不到（用于 UI 决定要不要显示占位） */
    fun hasFailed(url: String?): Boolean = url != null && failed.contains(url)

    private fun download(url: String, targetWidthPx: Int): Bitmap? {
        var conn: HttpURLConnection? = null
        return try {
            conn = (URL(url).openConnection() as HttpURLConnection).apply {
                connectTimeout = 8000
                readTimeout = 10000
                instanceFollowRedirects = true
                setRequestProperty("User-Agent", UA)
                setRequestProperty("Accept", "image/*")
            }
            if (conn.responseCode !in 200..299) return null
            val bytes = conn.inputStream.use { it.readBytes() }
            if (bytes.isEmpty()) return null

            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
            if (bounds.outWidth <= 0) return null

            val opts = BitmapFactory.Options().apply {
                inSampleSize = sampleSize(bounds.outWidth, targetWidthPx)
                inPreferredConfig = Bitmap.Config.RGB_565
            }
            BitmapFactory.decodeByteArray(bytes, 0, bytes.size, opts)
        } catch (t: Throwable) {
            null
        } finally {
            conn?.disconnect()
        }
    }

    private fun sampleSize(sourceWidth: Int, targetWidth: Int): Int {
        if (targetWidth <= 0) return 2
        var sample = 1
        while (sourceWidth / (sample * 2) >= targetWidth) sample *= 2
        return sample
    }
}

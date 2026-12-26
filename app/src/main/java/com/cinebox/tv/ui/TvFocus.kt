package com.cinebox.tv.ui

import android.view.View

/** 电视端通用的小工具：焦点放大 + 轻微上浮 */
object TvFocus {

    /**
     * 挂上焦点放大动画。
     * 关键点：如果这个 View 已经有自己的焦点监听（例如分区按钮要靠它重绘高亮底色），
     * 必须把它「串」起来一起调用，而不是覆盖掉——否则焦点动了但高亮不跟。
     */
    fun attach(vararg views: View) {
        views.forEach { v ->
            val existing = v.onFocusChangeListener
            v.setOnFocusChangeListener { view, hasFocus ->
                existing?.onFocusChange(view, hasFocus)
                view.animate()
                    .scaleX(if (hasFocus) 1.06f else 1f)
                    .scaleY(if (hasFocus) 1.06f else 1f)
                    .setDuration(120)
                    .start()
                view.elevation = if (hasFocus) 12f else 0f
            }
        }
    }

    fun formatDuration(ms: Long): String {
        if (ms <= 0) return "--:--"
        val totalSeconds = ms / 1000
        val h = totalSeconds / 3600
        val m = (totalSeconds % 3600) / 60
        val s = totalSeconds % 60
        return if (h > 0) String.format("%d:%02d:%02d", h, m, s)
        else String.format("%02d:%02d", m, s)
    }
}

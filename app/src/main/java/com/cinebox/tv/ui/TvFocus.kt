package com.cinebox.tv.ui

import android.view.View

/** 电视端通用的小工具：焦点放大 + 轻微上浮 */
object TvFocus {

    fun attach(vararg views: View) {
        views.forEach { v ->
            v.setOnFocusChangeListener { view, hasFocus ->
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

package com.cinebox.tv.data

import android.content.Context
import com.cinebox.tv.audio.AudioGain

/** 应用设置 */
class SettingsStore(context: Context) {

    private val prefs = context.applicationContext
        .getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    var autoResume: Boolean
        get() = prefs.getBoolean(KEY_RESUME, true)
        set(value) = prefs.edit().putBoolean(KEY_RESUME, value).apply()

    var hdOnly: Boolean
        get() = prefs.getBoolean(KEY_HD, false)
        set(value) = prefs.edit().putBoolean(KEY_HD, value).apply()

    /** 每天自动刷新一次订阅清单 */
    var autoRefresh: Boolean
        get() = prefs.getBoolean(KEY_AUTO_REFRESH, true)
        set(value) = prefs.edit().putBoolean(KEY_AUTO_REFRESH, value).apply()

    /** 上次自动刷新的时间戳（毫秒） */
    var lastAutoRefresh: Long
        get() = prefs.getLong(KEY_LAST_AUTO_REFRESH, 0L)
        set(value) = prefs.edit().putLong(KEY_LAST_AUTO_REFRESH, value).apply()

    var lastSourceId: String?
        get() = prefs.getString(KEY_LAST_SOURCE, null)
        set(value) = prefs.edit().putString(KEY_LAST_SOURCE, value).apply()

    /** 内置音量增强倍数（1.0x ~ 3.0x），默认 1.6x；由 GainAudioProcessor 做固定增益+软限幅 */
    var volumeBoost: Float
        get() = AudioGain.clamp(prefs.getFloat(KEY_VOLUME_BOOST, AudioGain.DEFAULT_GAIN))
        set(value) = prefs.edit().putFloat(KEY_VOLUME_BOOST, AudioGain.clamp(value)).apply()

    companion object {
        private const val PREFS = "cinebox_settings"
        private const val KEY_RESUME = "auto_resume"
        private const val KEY_HD = "hd_only"
        private const val KEY_LAST_SOURCE = "last_source"
        private const val KEY_AUTO_REFRESH = "auto_refresh"
        private const val KEY_LAST_AUTO_REFRESH = "last_auto_refresh"
        private const val KEY_VOLUME_BOOST = "volume_boost"
    }
}

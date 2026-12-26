package com.cinebox.tv.data

import android.content.Context
import android.content.SharedPreferences

/**
 * 本地设置：音量增强、播放偏好等。
 * 不保存任何直播源内容，只保存用户操作产生的偏好。
 */
class SettingsStore(context: Context) {
    private val prefs: SharedPreferences = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    var volumeBoost: Float
        get() = AudioGain.clamp(prefs.getFloat(KEY_VOLUME_BOOST, AudioGain.DEFAULT_GAIN))
        set(value) {
            prefs.edit().putFloat(KEY_VOLUME_BOOST, AudioGain.clamp(value)).apply()
        }

    var lastSourceId: String?
        get() = prefs.getString(KEY_LAST_SOURCE_ID, null)
        set(value) = prefs.edit().putString(KEY_LAST_SOURCE_ID, value).apply()

    var autoplayOnStart: Boolean
        get() = prefs.getBoolean(KEY_AUTOPLAY, true)
        set(value) = prefs.edit().putBoolean(KEY_AUTOPLAY, value).apply()

    var maintainAuto: Boolean
        get() = prefs.getBoolean(KEY_MAINTAIN_AUTO, true)
        set(value) = prefs.edit().putBoolean(KEY_MAINTAIN_AUTO, value).apply()

    var maintainIntervalHours: Int
        get() = prefs.getInt(KEY_MAINTAIN_INTERVAL, 24).coerceIn(1, 168)
        set(value) = prefs.edit().putInt(KEY_MAINTAIN_INTERVAL, value.coerceIn(1, 168)).apply()

    var lastMaintainAt: Long
        get() = prefs.getLong(KEY_LAST_MAINTAIN_AT, 0L)
        set(value) = prefs.edit().putLong(KEY_LAST_MAINTAIN_AT, value).apply()

    var updateChannel: String
        get() = prefs.getString(KEY_UPDATE_CHANNEL, "stable") ?: "stable"
        set(value) = prefs.edit().putString(KEY_UPDATE_CHANNEL, value).apply()

    var updateCheckAt: Long
        get() = prefs.getLong(KEY_UPDATE_CHECK_AT, 0L)
        set(value) = prefs.edit().putLong(KEY_UPDATE_CHECK_AT, value).apply()

    /** 1.9.17：旧安装中保存的非默认增益再重置一次，之后用户手动选择的档位仍保留。 */
    fun migrateVolumeBoostIfNeeded() {
        if (prefs.getBoolean(KEY_VOLUME_MIGRATED, false)) return
        val saved = prefs.getFloat(KEY_VOLUME_BOOST, AudioGain.DEFAULT_GAIN)
        if (saved > 1.01f) {
            prefs.edit()
                .putFloat(KEY_VOLUME_BOOST, AudioGain.DEFAULT_GAIN)
                .putBoolean(KEY_VOLUME_MIGRATED, true)
                .apply()
        } else {
            prefs.edit().putBoolean(KEY_VOLUME_MIGRATED, true).apply()
        }
    }

    companion object {
        private const val PREFS_NAME = "cinebox_settings"
        private const val KEY_VOLUME_BOOST = "volume_boost"
        private const val KEY_VOLUME_MIGRATED = "volume_boost_migrated_1917"
        private const val KEY_LAST_SOURCE_ID = "last_source_id"
        private const val KEY_AUTOPLAY = "autoplay_on_start"
        private const val KEY_MAINTAIN_AUTO = "maintain_auto"
        private const val KEY_MAINTAIN_INTERVAL = "maintain_interval_hours"
        private const val KEY_LAST_MAINTAIN_AT = "last_maintain_at"
        private const val KEY_UPDATE_CHANNEL = "update_channel"
        private const val KEY_UPDATE_CHECK_AT = "update_check_at"
    }
}

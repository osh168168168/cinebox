package com.cinebox.tv.data

import android.content.Context
import android.content.SharedPreferences

class SettingsStore private constructor(context: Context) {
    private val prefs: SharedPreferences = context.getSharedPreferences("cinebox_settings", Context.MODE_PRIVATE)

    var volumeBoost: Float
        get() = prefs.getFloat(KEY_VOLUME_BOOST, 1.0f).coerceIn(0.5f, 2.0f)
        set(value) = prefs.edit().putFloat(KEY_VOLUME_BOOST, value.coerceIn(0.5f, 2.0f)).apply()

    var volumeBoostMigrated1916: Boolean
        get() = prefs.getBoolean(KEY_VOLUME_MIGRATED_1916, false)
        set(value) = prefs.edit().putBoolean(KEY_VOLUME_MIGRATED_1916, value).apply()

    fun migrateVolumeBoostIfNeeded() {
        if (volumeBoostMigrated1916) return
        // 1.9.16 前默认值曾被调到 1.6x，会放大底噪。只迁移旧默认值，
        // 不覆盖用户在新版本里手动设置的音量。
        if (volumeBoost > 1.01f) volumeBoost = 1.0f
        volumeBoostMigrated1916 = true
    }

    var lastSourceUrl: String?
        get() = prefs.getString(KEY_LAST_SOURCE, null)
        set(value) = prefs.edit().putString(KEY_LAST_SOURCE, value).apply()

    var lastChannelName: String?
        get() = prefs.getString(KEY_LAST_CHANNEL, null)
        set(value) = prefs.edit().putString(KEY_LAST_CHANNEL, value).apply()

    var lastSection: String?
        get() = prefs.getString(KEY_LAST_SECTION, null)
        set(value) = prefs.edit().putString(KEY_LAST_SECTION, value).apply()

    var autoRefreshEnabled: Boolean
        get() = prefs.getBoolean(KEY_AUTO_REFRESH, true)
        set(value) = prefs.edit().putBoolean(KEY_AUTO_REFRESH, value).apply()

    var refreshIntervalMinutes: Int
        get() = prefs.getInt(KEY_REFRESH_INTERVAL, 30).coerceIn(5, 1440)
        set(value) = prefs.edit().putInt(KEY_REFRESH_INTERVAL, value.coerceIn(5, 1440)).apply()

    var updateCheckEnabled: Boolean
        get() = prefs.getBoolean(KEY_UPDATE_CHECK, true)
        set(value) = prefs.edit().putBoolean(KEY_UPDATE_CHECK, value).apply()

    var updateChannel: String
        get() = prefs.getString(KEY_UPDATE_CHANNEL, "stable") ?: "stable"
        set(value) = prefs.edit().putString(KEY_UPDATE_CHANNEL, value).apply()

    var updateIgnoredVersion: String?
        get() = prefs.getString(KEY_UPDATE_IGNORED, null)
        set(value) = prefs.edit().putString(KEY_UPDATE_IGNORED, value).apply()

    var updateDownloadUrl: String?
        get() = prefs.getString(KEY_UPDATE_DOWNLOAD_URL, null)
        set(value) = prefs.edit().putString(KEY_UPDATE_DOWNLOAD_URL, value).apply()

    var updateDownloadedVersion: String?
        get() = prefs.getString(KEY_UPDATE_DOWNLOADED_VERSION, null)
        set(value) = prefs.edit().putString(KEY_UPDATE_DOWNLOADED_VERSION, value).apply()

    var updateDownloadedPath: String?
        get() = prefs.getString(KEY_UPDATE_DOWNLOADED_PATH, null)
        set(value) = prefs.edit().putString(KEY_UPDATE_DOWNLOADED_PATH, value).apply()

    var starMoviesEnabled: Boolean
        get() = prefs.getBoolean(KEY_STAR_MOVIES, true)
        set(value) = prefs.edit().putBoolean(KEY_STAR_MOVIES, value).apply()

    companion object {
        private const val KEY_VOLUME_BOOST = "volume_boost"
        private const val KEY_VOLUME_MIGRATED_1916 = "volume_boost_migrated_1916"
        private const val KEY_LAST_SOURCE = "last_source_url"
        private const val KEY_LAST_CHANNEL = "last_channel_name"
        private const val KEY_LAST_SECTION = "last_section"
        private const val KEY_AUTO_REFRESH = "auto_refresh_enabled"
        private const val KEY_REFRESH_INTERVAL = "refresh_interval_minutes"
        private const val KEY_UPDATE_CHECK = "update_check_enabled"
        private const val KEY_UPDATE_CHANNEL = "update_channel"
        private const val KEY_UPDATE_IGNORED = "update_ignored_version"
        private const val KEY_UPDATE_DOWNLOAD_URL = "update_download_url"
        private const val KEY_UPDATE_DOWNLOADED_VERSION = "update_downloaded_version"
        private const val KEY_UPDATE_DOWNLOADED_PATH = "update_downloaded_path"
        private const val KEY_STAR_MOVIES = "star_movies_enabled"

        @Volatile
        private var instance: SettingsStore? = null

        fun get(context: Context): SettingsStore = instance ?: synchronized(this) {
            instance ?: SettingsStore(context.applicationContext).also { instance = it }
        }
    }
}

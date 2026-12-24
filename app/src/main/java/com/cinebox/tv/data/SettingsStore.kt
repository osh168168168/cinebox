package com.cinebox.tv.data

import android.content.Context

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

    var lastSourceId: String?
        get() = prefs.getString(KEY_LAST_SOURCE, null)
        set(value) = prefs.edit().putString(KEY_LAST_SOURCE, value).apply()

    companion object {
        private const val PREFS = "cinebox_settings"
        private const val KEY_RESUME = "auto_resume"
        private const val KEY_HD = "hd_only"
        private const val KEY_LAST_SOURCE = "last_source"
    }
}

package com.cinebox.tv

import android.app.Application

class CineBoxApp : Application() {

    override fun onCreate() {
        super.onCreate()
        instance = this
    }

    companion object {
        lateinit var instance: CineBoxApp
            private set
    }
}

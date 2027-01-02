package io.github.ryanwang2333.rw_player

import android.app.Application

class RwPlayerApplication : Application() {
    override fun onCreate() {
        super.onCreate()
        RwCrashLog.install(this)
    }
}

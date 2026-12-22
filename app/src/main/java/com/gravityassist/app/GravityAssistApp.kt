package com.gravityassist.app

import android.app.Application
import com.gravityassist.app.data.SettingsStore

class GravityAssistApp : Application() {
    lateinit var settingsStore: SettingsStore
        private set

    override fun onCreate() {
        super.onCreate()
        settingsStore = SettingsStore(this)
    }
}

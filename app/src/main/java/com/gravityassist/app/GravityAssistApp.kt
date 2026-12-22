package com.gravityassist.app

import android.app.Application
import com.gravityassist.app.data.SettingsStore
import com.gravityassist.app.live.LiveSessionController
import com.gravityassist.app.memory.MemoryStore

class GravityAssistApp : Application() {
    lateinit var settingsStore: SettingsStore
        private set
    lateinit var memory: MemoryStore
        private set
    lateinit var liveSession: LiveSessionController
        private set

    override fun onCreate() {
        super.onCreate()
        settingsStore = SettingsStore(this)
        memory = MemoryStore(this)
        liveSession = LiveSessionController(this, settingsStore, memory)
    }
}

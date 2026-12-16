package com.goutoujunshi.android

import android.app.Application
import com.goutoujunshi.android.ai.AdvisorEngine
import com.goutoujunshi.android.data.AppSettings
import com.goutoujunshi.android.data.MemoryStore

class GoutouApplication : Application() {
    lateinit var settings: AppSettings
        private set
    lateinit var memoryStore: MemoryStore
        private set
    lateinit var advisorEngine: AdvisorEngine
        private set

    override fun onCreate() {
        super.onCreate()
        settings = AppSettings(this)
        memoryStore = MemoryStore(this)
        advisorEngine = AdvisorEngine(this, settings, memoryStore)
    }
}

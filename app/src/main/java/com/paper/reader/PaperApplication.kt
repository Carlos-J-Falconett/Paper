package com.paper.reader

import com.paper.reader.core.diagnostics.CrashReporter
import android.app.Application

class PaperApplication : Application() {
    lateinit var container: AppContainer
        private set

    override fun onCreate() {
        super.onCreate()
        // First, so a crash anywhere after this (even while starting up) is kept for the next launch.
        CrashReporter.install(this)
        container = AppContainer(this)
    }
}

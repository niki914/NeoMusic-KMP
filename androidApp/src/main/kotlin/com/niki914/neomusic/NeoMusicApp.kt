package com.niki914.neomusic

import android.app.Application
import com.niki914.neomusic.app.AppContainer

class NeoMusicApp : Application() {

    lateinit var container: AppContainer
        private set

    override fun onCreate() {
        super.onCreate()
        container = AppContainer.get(applicationContext)
    }
}

package io.github.khazens.onlypdf

import android.app.Application

class OnlyPdfApplication : Application() {
    val container: AppContainer by lazy { AppContainer(this) }

    override fun onCreate() {
        super.onCreate()
        container.startUp()
    }
}

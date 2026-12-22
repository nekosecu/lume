package tv.lume.launcher

import android.app.Application

class App : Application() {
    override fun onCreate() {
        super.onCreate()
        Net.start(this)
        Catalog.start(this)
        Images.start(this)
        Apps.start(this)
    }

    override fun onTrimMemory(level: Int) {
        super.onTrimMemory(level)
        // Another app is on screen and memory is wanted: posters come back from disk in a moment.
        if (level >= TRIM_MEMORY_BACKGROUND || level == TRIM_MEMORY_RUNNING_CRITICAL) Images.trim()
    }
}

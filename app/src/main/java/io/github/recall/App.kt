package io.github.recall

import android.app.Application
import java.io.File

class App : Application() {
    lateinit var secrets: Secrets private set

    /** The collection: database, media, model weights and caches, laid out as on the desktop. */
    val collectionDir: File get() = File(filesDir, "recall")

    override fun onCreate() {
        super.onCreate()
        secrets = Secrets(this)
    }
}

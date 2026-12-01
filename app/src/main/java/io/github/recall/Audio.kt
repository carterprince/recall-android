package io.github.recall

import android.media.MediaPlayer
import java.io.File

/** Plays card sounds: one at a time, or a list in order. */
class Audio {
    private var player: MediaPlayer? = null
    private var queue: List<File> = emptyList()

    fun play(files: List<File>) {
        stop()
        queue = files.filter { it.isFile }
        next()
    }

    private fun next() {
        val file = queue.firstOrNull() ?: return
        queue = queue.drop(1)
        val mp = MediaPlayer()
        mp.setOnCompletionListener { it.release(); if (player === it) { player = null; next() } }
        mp.setOnErrorListener { p, _, _ -> p.release(); if (player === p) { player = null; next() }; true }
        player = mp
        try {
            mp.setDataSource(file.path)
            mp.prepare()
            mp.start()
        } catch (_: Exception) {
            mp.release()
            player = null
            next()
        }
    }

    fun stop() {
        queue = emptyList()
        player?.let { runCatching { it.stop() }; it.release() }
        player = null
    }
}

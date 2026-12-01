package io.github.recall.core

/** Progress text from a long native operation, sent on the calling thread. */
fun interface Progress {
    fun update(text: String)
}

/**
 * The desktop app's Rust core (`recall-core`) over JNI. Every call blocks and returns
 * JSON (or "null"); failures throw [RuntimeException] with a readable message.
 */
object Native {
    init { System.loadLibrary("recall_jni") }

    external fun open(dir: String, progress: Progress?): String
    external fun home(): String
    /** The card to show now in [deck] with its subdecks (0: Study All). */
    external fun next(deck: Long): String
    external fun answer(card: Long, ease: Int, durationMs: Long, deck: Long): String
    external fun undo(): String
    external fun canUndo(): Boolean
    external fun suspend(card: Long, deck: Long): String
    external fun setInStudyAll(deck: Long, include: Boolean): String
    external fun deleteDeck(deck: Long, progress: Progress?): String
    external fun importPackage(path: String, progress: Progress?): String
    external fun saveSettings(settings: String): String
    external fun exportBackup(dest: String): String
    external fun saveCache()

    external fun downloadModel(progress: Progress?): String
    external fun removeModel(progress: Progress?): String
    external fun modelPage(): String

    external fun syncAccount(): String
    external fun syncConnect(url: String, username: String, password: String): String
    external fun syncRestore(url: String, username: String, password: String): String
    external fun syncDisconnect(): String
    external fun syncRun(progress: Progress?): String
}

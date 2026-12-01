package io.github.recall.ui

import android.app.Application
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.provider.OpenableColumns
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import io.github.recall.App
import io.github.recall.Audio
import io.github.recall.core.Card
import io.github.recall.core.Home
import io.github.recall.core.Native
import io.github.recall.core.Parse
import io.github.recall.core.Progress
import io.github.recall.core.Settings
import java.io.File
import java.time.LocalTime
import java.time.format.DateTimeFormatter
import java.util.concurrent.Executors
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

enum class Screen { Home, Study, Settings }

data class Study(
    val deck: Long,
    val deckName: String,
    val card: Card? = null,
    /** True once the first card has loaded. */
    val loaded: Boolean = false,
    val answerShown: Boolean = false,
    val shownAt: Long = SystemClock.elapsedRealtime(),
    val inProgress: Int? = null,
)

data class Problem(val title: String, val message: String)

/** One background thread with a large stack, for the Rust core's deep recursion (HTML parsing). */
private fun worker(name: String): CoroutineDispatcher =
    Executors.newSingleThreadExecutor { r -> Thread(null, r, name, 64L shl 20) }.asCoroutineDispatcher()

class MainViewModel(application: Application) : AndroidViewModel(application) {
    private val app = application as App
    /** Collection operations, one at a time. */
    private val core = worker("recall-core")
    /** Network work (sync, model download), which locks the collection only briefly. */
    private val net = worker("recall-net")
    private val main = Handler(Looper.getMainLooper())
    val audio = Audio()
    val mediaDir get() = File(app.collectionDir, "media")

    var screen by mutableStateOf(Screen.Home); private set
    /** Home is replaced by a progress message while this is set. */
    var loading by mutableStateOf<String?>("Opening collection…"); private set
    var home by mutableStateOf<Home?>(null); private set
    /** Model download progress, shown in the banner. */
    var downloading by mutableStateOf<String?>(null); private set
    var study by mutableStateOf<Study?>(null); private set
    var problem by mutableStateOf<Problem?>(null)
    private var busy = false

    private val messageFlow = MutableSharedFlow<String>(extraBufferCapacity = 8)
    val messages: SharedFlow<String> = messageFlow
    fun message(text: String) { messageFlow.tryEmit(text) }

    val sync = SyncController()

    private fun progress(set: (String) -> Unit) = Progress { text -> main.post { set(text) } }
    private val loadingProgress = progress { loading = it }

    private fun fail(title: String, e: Throwable) { problem = Problem(title, e.message ?: e.javaClass.simpleName) }

    init {
        viewModelScope.launch {
            runCatching { withContext(core) { Parse.home(Native.open(app.collectionDir.path, loadingProgress)) } }
                .onSuccess { home = it; loading = null; sync.restore() }
                .onFailure { loading = null; fail("Could not open the collection", it) }
        }
    }

    fun refreshHome() {
        viewModelScope.launch {
            runCatching { withContext(core) { Parse.home(Native.home()) } }.onSuccess { home = it }.onFailure { fail("Could not load decks", it) }
        }
    }

    /** Run a collection operation with the home page showing [text] meanwhile. */
    private fun withLoading(text: String, title: String, work: () -> Home, done: (Home) -> Unit = {}) {
        if (screen == Screen.Study) closeStudy()
        loading = text
        viewModelScope.launch {
            runCatching { withContext(core) { work() } }
                .onSuccess { home = it; done(it) }
                .onFailure { fail(title, it); refreshHome() }
            loading = null
        }
    }

    fun saveCache() { viewModelScope.launch(core) { Native.saveCache() } }

    // ---------------------------------------------------------------- navigation

    fun openSettings() { screen = Screen.Settings }

    /** Back from settings or study. Returns false at home. */
    fun back(): Boolean = when (screen) {
        Screen.Home -> false
        Screen.Study -> { closeStudy(); true }
        Screen.Settings -> { screen = Screen.Home; refreshHome(); true }
    }

    // ---------------------------------------------------------------- study

    fun startStudy(deck: Long, name: String) {
        study = Study(deck, name)
        screen = Screen.Study
        load { Native.next(deck) }
    }

    private fun closeStudy() {
        audio.stop()
        study = null
        screen = Screen.Home
        refreshHome()
        sync.request()
    }

    /** Run a collection operation that ends with the card to show next. */
    private fun load(fromUndo: Boolean = false, op: () -> String) {
        if (busy) return
        busy = true
        viewModelScope.launch {
            val result = runCatching { withContext(core) { Parse.card(op()) } }
            busy = false
            val s = study ?: return@launch
            result.onSuccess { card -> show(s, card, fromUndo) }.onFailure { fail("Something went wrong", it) }
        }
    }

    private fun show(s: Study, card: Card?, fromUndo: Boolean) {
        audio.stop()
        study = s.copy(card = card, loaded = true, answerShown = false, shownAt = SystemClock.elapsedRealtime(),
            inProgress = if (fromUndo) s.inProgress else card?.inProgress)
        card?.let { audio.play(it.questionSounds.map { f -> File(mediaDir, f) }) }
    }

    fun showAnswer() {
        val s = study ?: return
        val card = s.card ?: return
        if (s.answerShown || busy) return
        study = s.copy(answerShown = true)
        audio.play(card.answerSounds.map { File(mediaDir, it) })
    }

    /** Space/Enter: show the answer, or answer Good. */
    fun primary() {
        val s = study ?: return
        if (s.answerShown) rate(3) else showAnswer()
    }

    fun rate(ease: Int) {
        val s = study ?: return
        val card = s.card ?: return
        if (!s.answerShown || busy) return
        val duration = SystemClock.elapsedRealtime() - s.shownAt
        load { Native.answer(card.id, ease, duration, s.deck) }
    }

    fun undo() {
        val s = study ?: return
        if (busy) return
        if (s.answerShown) {
            audio.stop()
            study = s.copy(answerShown = false)
            return
        }
        viewModelScope.launch {
            if (!withContext(core) { Native.canUndo() }) { message("Nothing to undo"); return@launch }
            load(fromUndo = true) { Native.undo() }
        }
    }

    fun suspendCard() {
        val s = study ?: return
        val card = s.card ?: return
        message("Card suspended")
        load { Native.suspend(card.id, s.deck) }
    }

    // ---------------------------------------------------------------- decks

    fun setInStudyAll(deck: Long, include: Boolean) {
        viewModelScope.launch {
            runCatching { withContext(core) { Parse.home(Native.setInStudyAll(deck, include)) } }
                .onSuccess { home = it }.onFailure { fail("Could not change Study All", it) }
        }
    }

    fun deleteDeck(deck: Long) =
        withLoading("Deleting…", "Could not delete the deck", { Parse.home(Native.deleteDeck(deck, loadingProgress)) })

    fun import(uri: Uri) {
        val resolver = app.contentResolver
        val name = resolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
            if (c.moveToFirst()) c.getString(0) else null
        } ?: "package.apkg"
        val file = File(app.cacheDir, "import-" + name.replace('/', '_'))
        var summary = ""
        withLoading("Importing…", "Import failed", {
            try {
                file.outputStream().use { out -> resolver.openInputStream(uri)!!.use { it.copyTo(out) } }
                val s = Parse.import(Native.importPackage(file.path, loadingProgress))
                summary = "Imported ${s.notes} notes, ${s.cards} cards, ${s.reviews} reviews and ${s.media} media files"
                Parse.home(Native.home())
            } finally {
                file.delete()
            }
        }) { message(summary); sync.request() }
    }

    fun backup(uri: Uri) {
        message("Backing up…")
        viewModelScope.launch {
            val file = File(app.cacheDir, "backup.zip")
            runCatching {
                withContext(core) {
                    try {
                        Native.exportBackup(file.path)
                        app.contentResolver.openOutputStream(uri, "wt")!!.use { out -> file.inputStream().use { it.copyTo(out) } }
                    } finally {
                        file.delete()
                    }
                }
            }.onSuccess { message("Backup saved") }.onFailure { fail("Could not back up the collection", it) }
        }
    }

    // ---------------------------------------------------------------- settings and model

    fun saveSettings(settings: Settings) {
        home = home?.copy(settings = settings)
        viewModelScope.launch {
            runCatching { withContext(core) { Native.saveSettings(settings.toJson()) } }.onFailure { fail("Could not save settings", it) }
        }
    }

    fun modelPage(): String = Native.modelPage()

    fun downloadModel() {
        if (downloading != null) return
        if (screen == Screen.Study) closeStudy()
        downloading = "Downloading RWKV-Instant…"
        viewModelScope.launch {
            // Downloading needs no lock; loading the model then replays the history.
            val result = runCatching {
                withContext(net) {
                    Native.downloadModel(progress { text ->
                        if (text.startsWith("Downloading")) downloading = text else { loading = text; downloading = null }
                    })
                }
            }
            downloading = null
            loading = null
            result.onSuccess { home = Parse.home(it); message("RWKV-Instant installed") }
                .onFailure { fail("Download failed", it); refreshHome() }
        }
    }

    fun removeModel() = withLoading("Loading memory model…", "Could not load the memory model",
        { Parse.home(Native.removeModel(loadingProgress)) }) { message("Using FSRS") }

    override fun onCleared() {
        audio.stop()
        Native.saveCache()
    }

    // ---------------------------------------------------------------- sync

    enum class SyncKind { Offline, Busy, Synced, Problem }
    data class SyncStatus(val kind: SyncKind, val detail: String)

    /**
     * Background sync with a WebDAV server, like the desktop: every couple of minutes while
     * the app is open, when it returns to the foreground, and after studying.
     */
    inner class SyncController {
        var status by mutableStateOf(SyncStatus(SyncKind.Offline, OFFLINE)); private set
        var account by mutableStateOf<io.github.recall.core.SyncAccount?>(null); private set
        val connected get() = account != null && restored
        private var restored = false
        private var running = false
        private var again = false
        private var generation = 0
        private var last = 0L

        private fun key(url: String, username: String) = "sync\n$url\n$username"

        fun restore() {
            val generation = generation
            viewModelScope.launch {
                val saved = runCatching { withContext(core) { Parse.account(Native.syncAccount()) } }.getOrNull() ?: return@launch
                val password = withContext(net) { app.secrets.get(key(saved.url, saved.username)) }
                if (generation != this@SyncController.generation) return@launch
                account = saved
                if (password.isNullOrEmpty()) {
                    status = SyncStatus(SyncKind.Problem, "The sync password is not saved on this device. Disconnect and connect again.")
                    return@launch
                }
                runCatching { withContext(net) { Native.syncRestore(saved.url, saved.username, password) } }
                    .onSuccess { restored = true; request() }
                    .onFailure { status = SyncStatus(SyncKind.Problem, it.message ?: "Could not restore the sync connection.") }
            }
        }

        /** Returns an error message, or null when connected. */
        suspend fun connect(url: String, username: String, password: String): String? {
            generation++
            val generation = generation
            status = SyncStatus(SyncKind.Busy, "Connecting to the sync server…")
            val result = runCatching {
                withContext(net) {
                    val a = Parse.account(Native.syncConnect(url, username.trim(), password))!!
                    app.secrets.put(key(a.url, a.username), password)
                    a
                }
            }
            if (generation != this.generation) return null
            return result.fold({
                account = it
                restored = true
                running = false
                request()
                null
            }, {
                status = SyncStatus(SyncKind.Offline, OFFLINE)
                it.message ?: "Could not connect."
            })
        }

        fun disconnect() {
            generation++
            running = false
            again = false
            account?.let { app.secrets.remove(key(it.url, it.username)) }
            account = null
            restored = false
            viewModelScope.launch { runCatching { withContext(core) { Native.syncDisconnect() } } }
            status = SyncStatus(SyncKind.Offline, OFFLINE)
            message("Disconnected from the sync server. Your decks and history are kept on this device.")
        }

        /** Sync if the last pass started at least [minimumSeconds] ago. */
        fun requestIfStale(minimumSeconds: Int) {
            if (SystemClock.elapsedRealtime() - last >= minimumSeconds * 1000L) request()
        }

        /** Run a sync pass now (or right after the current one). */
        fun request() {
            if (!connected) return
            if (running) { again = true; return }
            running = true
            again = false
            last = SystemClock.elapsedRealtime()
            status = SyncStatus(SyncKind.Busy, "Syncing…")
            val generation = generation
            viewModelScope.launch {
                val result = runCatching {
                    withContext(net) { Parse.sync(Native.syncRun(progress { if (running) status = SyncStatus(SyncKind.Busy, it) })) }
                }
                if (generation != this@SyncController.generation) return@launch
                running = false
                val time = " (" + LocalTime.now().format(DateTimeFormatter.ofPattern("h:mm a")) + ")"
                result.onSuccess { r ->
                    if (r.raced) again = true
                    if (r.changed && screen != Screen.Study) refreshHome()
                    val summary = if (r.uploaded == 0 && r.downloaded == 0) "Up to date."
                        else "Up to date. Uploaded ${r.uploaded} and downloaded ${r.downloaded} media files."
                    status = SyncStatus(SyncKind.Synced, summary + time)
                }.onFailure {
                    status = SyncStatus(SyncKind.Problem, "Sync failed$time: ${it.message}")
                }
                if (again) request()
            }
        }
    }

    companion object {
        const val OFFLINE = "Sync is not connected. Connect a WebDAV server to sync with your other devices."
    }
}

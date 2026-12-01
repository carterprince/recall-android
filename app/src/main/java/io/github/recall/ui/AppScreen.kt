package io.github.recall.ui

import android.content.Intent
import android.net.Uri
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import io.github.recall.BuildConfig
import kotlinx.coroutines.launch

@Composable
fun AppScreen(vm: MainViewModel) {
    val snackbar = remember { SnackbarHostState() }
    LaunchedEffect(Unit) { vm.messages.collect { snackbar.currentSnackbarData?.dismiss(); snackbar.showSnackbar(it) } }
    BackHandler(enabled = vm.screen != Screen.Home) { vm.back() }
    var dialog by remember { mutableStateOf<Dialog?>(null) }
    val show: (Dialog) -> Unit = { dialog = it }

    when (vm.screen) {
        Screen.Home -> HomeScreen(vm, snackbar, show)
        Screen.Study -> StudyScreen(vm, snackbar)
        Screen.Settings -> SettingsScreen(vm, snackbar, show)
    }

    vm.problem?.let { p ->
        AlertDialog(onDismissRequest = { vm.problem = null }, title = { Text(p.title) }, text = { Text(p.message) },
            confirmButton = { TextButton({ vm.problem = null }) { Text("Close") } })
    }
    when (val d = dialog) {
        null -> {}
        Dialog.Download -> DownloadDialog(vm) { dialog = null }
        Dialog.Connect -> ConnectDialog(vm) { dialog = null }
        Dialog.SyncDetails -> SyncDetailsDialog(vm, show) { dialog = null }
        Dialog.About -> AboutDialog { dialog = null }
        is Dialog.DeleteDeck -> AlertDialog(
            onDismissRequest = { dialog = null },
            title = { Text("Delete ${d.name}?") },
            text = { Text("Its cards, subdecks and notes are removed. Review history is kept in case you import them again.") },
            confirmButton = { TextButton({ dialog = null; vm.deleteDeck(d.id) }) { Text("Delete") } },
            dismissButton = { TextButton({ dialog = null }) { Text("Cancel") } },
        )
    }
}

sealed interface Dialog {
    data object Download : Dialog
    data object Connect : Dialog
    data object SyncDetails : Dialog
    data object About : Dialog
    data class DeleteDeck(val id: Long, val name: String) : Dialog
}

private fun open(context: android.content.Context, url: String) =
    runCatching { context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url))) }

@Composable
private fun DownloadDialog(vm: MainViewModel, close: () -> Unit) {
    val context = LocalContext.current
    AlertDialog(
        onDismissRequest = close,
        title = { Text("Download RWKV-Instant?") },
        text = {
            Text("Recall can predict what you have forgotten with RWKV-Instant (the SM98 \"Small Instant-Only\" model by JSchoreels, 4 MB from GitHub).\n\n" +
                "The model weights are not under an open license. They were trained on the anki-revlogs-10k dataset, whose terms allow memory research and personal use; " +
                "whether the weights may be redistributed is still open upstream. Use them for personal and research use only.\n\n" +
                "Without them, Recall uses FSRS.", Modifier.verticalScroll(rememberScrollState()))
        },
        confirmButton = { TextButton({ close(); vm.downloadModel() }) { Text("Download") } },
        dismissButton = {
            TextButton({ close(); open(context, vm.modelPage()) }) { Text("Details") }
            TextButton(close) { Text("Cancel") }
        },
    )
}

@Composable
private fun ConnectDialog(vm: MainViewModel, close: () -> Unit) {
    val scope = rememberCoroutineScope()
    var url by remember { mutableStateOf(vm.sync.account?.url ?: "") }
    var username by remember { mutableStateOf(vm.sync.account?.username ?: "") }
    var password by remember { mutableStateOf("") }
    var error by remember { mutableStateOf<String?>(null) }
    var connecting by remember { mutableStateOf(false) }
    AlertDialog(
        onDismissRequest = { if (!connecting) close() },
        title = { Text("Connect Sync Server") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("Sync your decks, review history, and settings with a WebDAV server. The password is stored encrypted on this device.")
                OutlinedTextField(url, { url = it }, label = { Text("Server URL") }, placeholder = { Text("example.org/recall/") }, singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri))
                OutlinedTextField(username, { username = it }, label = { Text("Username") }, singleLine = true)
                OutlinedTextField(password, { password = it }, label = { Text("Password") }, singleLine = true,
                    visualTransformation = PasswordVisualTransformation(), keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password))
                error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
            }
        },
        confirmButton = {
            TextButton(enabled = !connecting && url.isNotBlank(), onClick = {
                connecting = true
                error = null
                scope.launch {
                    val e = vm.sync.connect(url, username, password)
                    connecting = false
                    if (e == null) close() else error = e
                }
            }) { Text(if (connecting) "Connecting…" else "Connect") }
        },
        dismissButton = { TextButton(close, enabled = !connecting) { Text("Cancel") } },
    )
}

@Composable
private fun SyncDetailsDialog(vm: MainViewModel, show: (Dialog) -> Unit, close: () -> Unit) {
    val status = vm.sync.status
    AlertDialog(
        onDismissRequest = close,
        title = { Text("Sync") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                vm.sync.account?.let { Text("${it.username} at ${it.url}", style = MaterialTheme.typography.bodySmall) }
                Text(status.detail)
            }
        },
        confirmButton = {
            TextButton(enabled = status.kind != MainViewModel.SyncKind.Busy, onClick = { close(); vm.sync.request() }) { Text("Sync Now") }
        },
        dismissButton = {
            TextButton({ close(); vm.sync.disconnect() }) { Text("Disconnect") }
            if (!vm.sync.connected) TextButton({ show(Dialog.Connect) }) { Text("Reconnect") }
        },
    )
}

@Composable
private fun AboutDialog(close: () -> Unit) {
    val context = LocalContext.current
    AlertDialog(
        onDismissRequest = close,
        title = { Text("Recall ${BuildConfig.VERSION_NAME}") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text("Flashcards without due dates: always study the card you are most likely to have forgotten.")
                Text("Memory model: RWKV-Instant by JSchoreels, and FSRS by Open Spaced Repetition.")
                Text("The SM98 weights are downloaded on request and are not covered by Recall's license (Apache-2.0). " +
                    "See WEIGHTS-NOTICE.md of the model package: personal and research use only.")
            }
        },
        confirmButton = { TextButton(close) { Text("Close") } },
        dismissButton = { TextButton({ open(context, "https://github.com/JSchoreels/anki-rwkv") }) { Text("RWKV-Instant") } },
    )
}

/** A dialog asking for a whole number in [range]. */
@Composable
fun NumberDialog(title: String, value: Int, range: IntRange, close: () -> Unit, save: (Int) -> Unit) {
    var text by remember { mutableStateOf(value.toString()) }
    val parsed = text.trim().toIntOrNull()?.takeIf { it in range }
    AlertDialog(
        onDismissRequest = close,
        title = { Text(title) },
        text = {
            OutlinedTextField(text, { text = it }, singleLine = true, isError = parsed == null,
                supportingText = { Text("${range.first} to ${range.last}") },
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number))
        },
        confirmButton = { TextButton(enabled = parsed != null, onClick = { save(parsed!!); close() }) { Text("Save") } },
        dismissButton = { TextButton(close) { Text("Cancel") } },
    )
}

package io.github.recall.ui

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.unit.dp
import io.github.recall.core.Settings
import java.time.LocalDate

private data class NumberEdit(val title: String, val value: Int, val range: IntRange, val save: (Int) -> Unit)

@Composable
private fun Header(text: String, description: String? = null) {
    Column(Modifier.padding(start = 16.dp, end = 16.dp, top = 20.dp, bottom = 4.dp)) {
        Text(text, style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.primary)
        description?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
    }
}

@Composable
private fun Row(title: String, subtitle: String?, enabled: Boolean = true, trailing: (@Composable () -> Unit)? = null, onClick: (() -> Unit)? = null) {
    ListItem(
        modifier = Modifier.alpha(if (enabled) 1f else 0.5f).let { if (onClick != null && enabled) it.clickable(onClick = onClick) else it },
        headlineContent = { Text(title) },
        supportingContent = subtitle?.let { { Text(it) } },
        trailingContent = trailing,
    )
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SettingsScreen(vm: MainViewModel, snackbar: SnackbarHostState, show: (Dialog) -> Unit) {
    val home = vm.home
    val s = home?.settings ?: Settings()
    var edit by remember { mutableStateOf<NumberEdit?>(null) }
    val import = importLauncher(vm)
    val backup = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/zip")) { uri -> uri?.let(vm::backup) }
    Scaffold(
        topBar = {
            TopAppBar(
                navigationIcon = { IconButton({ vm.back() }) { Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back") } },
                title = { Text("Settings") },
            )
        },
        snackbarHost = { SnackbarHost(snackbar) },
    ) { padding ->
        Column(Modifier.padding(padding).fillMaxSize().verticalScroll(rememberScrollState())) {
            Header("Study", "There are no due dates: Recall shows either a new card or the one you are most likely to have forgotten")
            Row("Cards in Progress", "New cards come in only while fewer studied cards than this are below target recall",
                trailing = { Text("${s.inProgress}") }) {
                edit = NumberEdit("Cards in Progress", s.inProgress, 0..999) { vm.saveSettings(s.copy(inProgress = it)) }
            }
            val target = Math.round(s.targetRecall * 100)
            Row("Target Recall", "Studied cards predicted below this are in progress", trailing = { Text("$target%") }) {
                edit = NumberEdit("Target Recall (%)", target, 0..99) { vm.saveSettings(s.copy(targetRecall = it / 100f)) }
            }
            Row("Rest Answered Cards", "Wait at least a minute before showing a card again, if other cards are available",
                trailing = { Switch(s.restAnswered, { vm.saveSettings(s.copy(restAnswered = it)) }) }) {
                vm.saveSettings(s.copy(restAnswered = !s.restAnswered))
            }
            Row("Limit New Cards per Day", "Off: no daily cap on new cards",
                trailing = { Switch(s.newPerDay != null, { vm.saveSettings(s.copy(newPerDay = if (it) 20 else null)) }) }) {
                vm.saveSettings(s.copy(newPerDay = if (s.newPerDay == null) 20 else null))
            }
            Row("New Cards per Day", null, enabled = s.newPerDay != null, trailing = { Text("${s.newPerDay ?: 20}") }) {
                edit = NumberEdit("New Cards per Day", s.newPerDay ?: 20, 0..9999) { vm.saveSettings(s.copy(newPerDay = it)) }
            }

            HorizontalDivider(Modifier.padding(top = 12.dp))
            Header("Memory Model")
            val rwkv = home?.rwkv == true
            Row(if (rwkv) "RWKV-Instant (SM98)" else "FSRS-6",
                if (rwkv) "Predicts the chance you recall each card right now from your whole review history"
                else "Fallback with default parameters. Download RWKV-Instant for better predictions")
            when {
                rwkv -> Row("Remove RWKV-Instant", null) { vm.back(); vm.removeModel() }
                vm.downloading != null -> Row(vm.downloading!!, null)
                else -> Row("Download RWKV-Instant…", null) { show(Dialog.Download) }
            }

            HorizontalDivider(Modifier.padding(top = 12.dp))
            Header("Sync", "Keep decks, review history, settings, and media in sync with your other devices through your own WebDAV server")
            val account = vm.sync.account
            if (account == null) {
                Row("Connect Sync Server…", vm.sync.status.detail) { show(Dialog.Connect) }
            } else {
                Row("${account.username} at ${account.url}", vm.sync.status.detail) { show(Dialog.SyncDetails) }
                Row("Sync Now", null, enabled = vm.sync.status.kind != MainViewModel.SyncKind.Busy) { vm.sync.request() }
                Row("Disconnect Sync Server", "Your decks and history are kept on this device") { vm.sync.disconnect() }
            }

            HorizontalDivider(Modifier.padding(top = 12.dp))
            Header("Collection")
            Row("Import Anki Deck…", ".apkg or .colpkg, with media and review history") { vm.back(); import.launch(arrayOf("*/*")) }
            Row("Back Up Collection…", "Save a zip of your database and media") { backup.launch("recall-backup-${LocalDate.now()}.zip") }
            Row("About Recall", null) { show(Dialog.About) }
        }
    }
    edit?.let { e -> NumberDialog(e.title, e.value, e.range, { edit = null }, e.save) }
}

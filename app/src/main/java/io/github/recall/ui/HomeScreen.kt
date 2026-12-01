package io.github.recall.ui

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ViewList
import androidx.compose.material.icons.filled.CloudDone
import androidx.compose.material.icons.filled.CloudOff
import androidx.compose.material.icons.filled.FileOpen
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Style
import androidx.compose.material.icons.filled.SyncProblem
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ListItem
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import io.github.recall.core.Deck
import java.time.LocalDate

@Composable
fun SyncButton(vm: MainViewModel, show: (Dialog) -> Unit) {
    val status = vm.sync.status
    IconButton(onClick = { show(if (vm.sync.account == null) Dialog.Connect else Dialog.SyncDetails) }) {
        when (status.kind) {
            MainViewModel.SyncKind.Busy -> CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp)
            MainViewModel.SyncKind.Synced -> Icon(Icons.Default.CloudDone, contentDescription = "Synced")
            MainViewModel.SyncKind.Problem -> Icon(Icons.Default.SyncProblem, contentDescription = "Sync problem", tint = MaterialTheme.colorScheme.error)
            MainViewModel.SyncKind.Offline -> Icon(Icons.Default.CloudOff, contentDescription = "Sync not connected")
        }
    }
}

@Composable
fun importLauncher(vm: MainViewModel) =
    rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri -> uri?.let(vm::import) }

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun HomeScreen(vm: MainViewModel, snackbar: SnackbarHostState, show: (Dialog) -> Unit) {
    val import = importLauncher(vm)
    val backup = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/zip")) { uri -> uri?.let(vm::backup) }
    var menu by remember { mutableStateOf(false) }
    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("Recall") },
                actions = {
                    SyncButton(vm, show)
                    IconButton(onClick = { import.launch(arrayOf("*/*")) }) { Icon(Icons.Default.FileOpen, contentDescription = "Import Anki Deck") }
                    Box {
                        IconButton(onClick = { menu = true }) { Icon(Icons.Default.MoreVert, contentDescription = "Main Menu") }
                        DropdownMenu(menu, { menu = false }) {
                            DropdownMenuItem({ Text("Import Anki Deck…") }, { menu = false; import.launch(arrayOf("*/*")) })
                            DropdownMenuItem({ Text("Back Up Collection…") }, { menu = false; backup.launch("recall-backup-${LocalDate.now()}.zip") })
                            DropdownMenuItem({ Text("Settings") }, { menu = false; vm.openSettings() })
                            DropdownMenuItem({ Text("About Recall") }, { menu = false; show(Dialog.About) })
                        }
                    }
                },
            )
        },
        snackbarHost = { SnackbarHost(snackbar) },
    ) { padding ->
        val home = vm.home
        val loading = vm.loading
        Column(Modifier.padding(padding).fillMaxSize()) {
            ModelBanner(vm, show)
            when {
                loading != null || home == null -> Column(Modifier.fillMaxSize(), verticalArrangement = Arrangement.Center, horizontalAlignment = Alignment.CenterHorizontally) {
                    if (loading != null) {
                        CircularProgressIndicator(Modifier.size(48.dp))
                        Spacer(Modifier.size(18.dp))
                        Text(loading, textAlign = TextAlign.Center, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
                home.decks.isEmpty() -> Empty { import.launch(arrayOf("*/*")) }
                else -> DeckList(vm, home.decks, show)
            }
        }
    }
}

@Composable
private fun ModelBanner(vm: MainViewModel, show: (Dialog) -> Unit) {
    val home = vm.home ?: return
    val downloading = vm.downloading
    if (home.rwkv && downloading == null) return
    Card(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.secondaryContainer)) {
        Row(Modifier.padding(start = 16.dp, end = 8.dp, top = 8.dp, bottom = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            val text = downloading ?: home.modelError?.let { "RWKV-Instant could not be loaded ($it). Using FSRS." }
                ?: "Using FSRS. Download RWKV-Instant for better recall predictions."
            Text(text, Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
            if (downloading == null) TextButton({ show(Dialog.Download) }) { Text("Download") }
            else CircularProgressIndicator(Modifier.padding(8.dp).size(20.dp), strokeWidth = 2.dp)
        }
    }
}

@Composable
private fun Empty(import: () -> Unit) {
    Column(Modifier.fillMaxSize().padding(32.dp), verticalArrangement = Arrangement.Center, horizontalAlignment = Alignment.CenterHorizontally) {
        Icon(Icons.Default.Style, contentDescription = null, Modifier.size(96.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
        Spacer(Modifier.size(16.dp))
        Text("No Cards Yet", style = MaterialTheme.typography.headlineSmall)
        Spacer(Modifier.size(8.dp))
        Text("Import an Anki deck (.apkg) or collection (.colpkg), including its media and review history", textAlign = TextAlign.Center,
            color = MaterialTheme.colorScheme.onSurfaceVariant)
        Spacer(Modifier.size(24.dp))
        Button(import) { Text("Import…") }
    }
}

@Composable
private fun Badge(count: Int) {
    if (count <= 0) return
    val (background, foreground) = badgeColors()
    Text("$count in progress", Modifier.background(background, RoundedCornerShape(50)).padding(horizontal = 10.dp, vertical = 3.dp),
        color = foreground, fontWeight = FontWeight.Bold, style = MaterialTheme.typography.labelMedium)
}

private fun subtitle(d: Deck): String {
    val parts = mutableListOf("${d.cards} card${if (d.cards == 1) "" else "s"}")
    if (!d.inStudyAll) parts += "not in Study All"
    if (d.new > 0) parts += "${d.new} new"
    d.meanRecall?.let { parts += "mean recall ${Math.round(it * 100)}%" }
    return parts.joinToString(" · ")
}

@Composable
private fun DeckList(vm: MainViewModel, decks: List<Deck>, show: (Dialog) -> Unit) {
    val top = decks.filter { it.depth == 0 && it.inStudyAll }
    val all = Deck(0, "All Decks", 0, top.sumOf { it.cards }, top.sumOf { it.new }, top.sumOf { it.belowTarget }, null, true)
    LazyColumn(contentPadding = PaddingValues(bottom = 24.dp)) {
        item {
            Card(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp).clickable { vm.startStudy(0, "All Decks") }) {
                ListItem(
                    headlineContent = { Text("Study All Decks") },
                    supportingContent = { Text(subtitle(all)) },
                    leadingContent = { Icon(Icons.AutoMirrored.Filled.ViewList, contentDescription = null) },
                    trailingContent = { Badge(all.belowTarget) },
                    colors = ListItemDefaults.colors(containerColor = androidx.compose.ui.graphics.Color.Transparent),
                )
            }
        }
        item {
            Text("Decks", Modifier.padding(start = 16.dp, top = 16.dp, bottom = 4.dp), style = MaterialTheme.typography.titleSmall,
                color = MaterialTheme.colorScheme.primary)
        }
        items(decks, key = { it.id }) { d -> DeckRow(vm, d, show) }
    }
}

@Composable
private fun DeckRow(vm: MainViewModel, d: Deck, show: (Dialog) -> Unit) {
    var menu by remember { mutableStateOf(false) }
    ListItem(
        modifier = Modifier.clickable { vm.startStudy(d.id, d.name.replace("::", " › ")) },
        headlineContent = { Text(d.shortName, Modifier.alpha(if (d.inStudyAll) 1f else 0.55f), maxLines = 2, overflow = TextOverflow.Ellipsis) },
        supportingContent = { Text(subtitle(d)) },
        leadingContent = if (d.depth > 0) { { Spacer(Modifier.width((16 * d.depth).dp)) } } else null,
        trailingContent = {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Badge(d.belowTarget)
                Box {
                    IconButton(onClick = { menu = true }) { Icon(Icons.Default.MoreVert, contentDescription = "Deck Menu") }
                    DropdownMenu(menu, { menu = false }) {
                        DropdownMenuItem(
                            text = { Text("Include in Study All") },
                            leadingIcon = { Checkbox(d.inStudyAll, onCheckedChange = null) },
                            onClick = { menu = false; vm.setInStudyAll(d.id, !d.inStudyAll) },
                        )
                        DropdownMenuItem({ Text("Delete Deck…") }, { menu = false; show(Dialog.DeleteDeck(d.id, d.shortName)) })
                    }
                }
            }
        },
    )
}

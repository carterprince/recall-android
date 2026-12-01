package io.github.recall.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.focusable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.Undo
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.isCtrlPressed
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun StudyScreen(vm: MainViewModel, snackbar: SnackbarHostState) {
    val s = vm.study ?: return
    val card = s.card
    var menu by remember { mutableStateOf(false) }
    val focus = remember { FocusRequester() }
    LaunchedEffect(Unit) { runCatching { focus.requestFocus() } }
    Scaffold(
        // Keyboard shortcuts, as on the desktop.
        modifier = Modifier.focusRequester(focus).focusable().onKeyEvent { e ->
            if (e.type != KeyEventType.KeyDown) return@onKeyEvent false
            when {
                e.key == Key.Z && e.isCtrlPressed -> vm.undo()
                e.key == Key.Spacebar || e.key == Key.Enter || e.key == Key.NumPadEnter -> vm.primary()
                e.key == Key.One || e.key == Key.NumPad1 -> vm.rate(1)
                e.key == Key.Two || e.key == Key.NumPad2 -> vm.rate(2)
                e.key == Key.Three || e.key == Key.NumPad3 -> vm.rate(3)
                e.key == Key.Four || e.key == Key.NumPad4 -> vm.rate(4)
                e.key == Key.At -> vm.suspendCard()
                else -> return@onKeyEvent false
            }
            true
        },
        topBar = {
            TopAppBar(
                navigationIcon = { IconButton({ vm.back() }) { Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back") } },
                title = {
                    Column {
                        Text(s.deckName, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        val parts = listOfNotNull(
                            card?.let { c -> if (c.recall != null) "Predicted recall ${Math.round(c.recall * 100)}%" else if (c.inProgress != null) "New card" else null },
                            s.inProgress?.let { if (it == 1) "1 card in progress" else "$it cards in progress" },
                        )
                        if (card != null && parts.isNotEmpty()) {
                            Text(parts.joinToString(" · "), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }
                },
                actions = {
                    IconButton({ vm.undo() }, enabled = card != null) { Icon(Icons.AutoMirrored.Filled.Undo, contentDescription = "Undo Answer") }
                    IconButton({ menu = true }, enabled = card != null) { Icon(Icons.Default.MoreVert, contentDescription = "Card Menu") }
                    DropdownMenu(menu, { menu = false }) {
                        DropdownMenuItem({ Text("Suspend Card") }, { menu = false; vm.suspendCard() })
                    }
                },
            )
        },
        bottomBar = { if (card != null) BottomButtons(vm, s.answerShown) },
        snackbarHost = { SnackbarHost(snackbar) },
    ) { padding ->
        when {
            !s.loaded -> Column(Modifier.padding(padding).fillMaxSize(), verticalArrangement = Arrangement.Center, horizontalAlignment = Alignment.CenterHorizontally) {
                CircularProgressIndicator()
            }
            card == null -> Column(Modifier.padding(padding).fillMaxSize().padding(32.dp), verticalArrangement = Arrangement.Center,
                horizontalAlignment = Alignment.CenterHorizontally) {
                Icon(Icons.Default.CheckCircle, contentDescription = null, Modifier.size(96.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
                Text("Nothing to Study", Modifier.padding(top = 16.dp, bottom = 8.dp), style = MaterialTheme.typography.headlineSmall)
                Text("Every card here is suspended, or today's new-card limit is reached", textAlign = TextAlign.Center,
                    color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            else -> BoxWithConstraints(Modifier.padding(padding).fillMaxSize()) {
                val height = maxHeight
                // Scroll back to the top for every new card and side.
                val scroll = remember(card.id, s.answerShown) { androidx.compose.foundation.ScrollState(0) }
                Column(
                    Modifier.fillMaxSize().verticalScroll(scroll)
                        .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null) { vm.showAnswer() },
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    Column(
                        Modifier.widthIn(max = 760.dp).fillMaxWidth().heightIn(min = height).padding(horizontal = 20.dp, vertical = 24.dp),
                        verticalArrangement = Arrangement.spacedBy(16.dp, Alignment.CenterVertically),
                    ) {
                        val size = (card.fontPx ?: 20f).coerceIn(12f, 48f)
                        CompositionLocalProvider(LocalTextStyle provides MaterialTheme.typography.bodyLarge.copy(fontSize = size.sp, lineHeight = (size * 1.35f).sp)) {
                            CardBlocks(if (s.answerShown) card.answer else card.question, vm.mediaDir) { vm.audio.play(listOf(it)) }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun BottomButtons(vm: MainViewModel, answerShown: Boolean) {
    Surface(tonalElevation = 3.dp) {
        Row(
            Modifier.fillMaxWidth().navigationBarsPadding().padding(12.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally),
        ) {
            if (!answerShown) {
                Button({ vm.showAnswer() }, Modifier.widthIn(max = 420.dp).fillMaxWidth().heightIn(min = 56.dp)) { Text("Show Answer") }
            } else {
                val colors = MaterialTheme.colorScheme
                Rating("Again", 1, Modifier.weight(1f), ButtonDefaults.buttonColors(containerColor = colors.errorContainer, contentColor = colors.onErrorContainer), vm)
                Rating("Hard", 2, Modifier.weight(1f), null, vm)
                Rating("Good", 3, Modifier.weight(1f), ButtonDefaults.buttonColors(), vm)
                Rating("Easy", 4, Modifier.weight(1f), null, vm)
            }
        }
    }
}

@Composable
private fun Rating(label: String, ease: Int, modifier: Modifier, colors: androidx.compose.material3.ButtonColors?, vm: MainViewModel) {
    val m = modifier.widthIn(max = 120.dp).heightIn(min = 56.dp)
    if (colors != null) Button({ vm.rate(ease) }, m, colors = colors) { Text(label, maxLines = 1) }
    else FilledTonalButton({ vm.rate(ease) }, m) { Text(label, maxLines = 1) }
}

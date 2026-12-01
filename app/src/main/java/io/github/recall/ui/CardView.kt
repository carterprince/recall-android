package io.github.recall.ui

import android.graphics.BitmapFactory
import androidx.compose.foundation.Image
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.VolumeUp
import androidx.compose.material.icons.filled.ExpandLess
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import io.github.recall.core.Align
import io.github.recall.core.Block
import io.github.recall.core.Markup
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

private fun Align.text() = when (this) { Align.Start -> TextAlign.Start; Align.Center -> TextAlign.Center; Align.End -> TextAlign.End }

@Composable
private fun MarkupText(markup: String, align: Align, modifier: Modifier = Modifier) {
    val link = MaterialTheme.colorScheme.primary
    val dark = isSystemInDarkTheme()
    val text = remember(markup, link, dark) { Markup.parse(markup, link, dark) }
    Text(text, modifier, textAlign = align.text(), style = LocalTextStyle.current)
}

/** Decodes a media image off the main thread, scaled down to at most ~2048 px. */
@Composable
private fun MediaImage(file: File, align: Align) {
    val bitmap by produceState<ImageBitmap?>(null, file) {
        value = withContext(Dispatchers.IO) {
            runCatching {
                val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                BitmapFactory.decodeFile(file.path, bounds)
                var sample = 1
                while (maxOf(bounds.outWidth, bounds.outHeight) / sample > 2048) sample *= 2
                BitmapFactory.decodeFile(file.path, BitmapFactory.Options().apply { inSampleSize = sample })?.asImageBitmap()
            }.getOrNull()
        }
    }
    val b = bitmap
    if (b != null) {
        Image(b, contentDescription = null, contentScale = ContentScale.Fit, alignment = when (align) {
            Align.Start -> Alignment.CenterStart; Align.Center -> Alignment.Center; Align.End -> Alignment.CenterEnd
        }, modifier = Modifier.fillMaxWidth().heightIn(max = 480.dp))
    } else if (!file.isFile) {
        Text("missing image: ${file.name}", Modifier.fillMaxWidth(), textAlign = align.text(), fontStyle = FontStyle.Italic,
            color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

/** Native views for rendered card content, like the desktop's GTK widgets. */
@Composable
fun ColumnScope.CardBlocks(blocks: List<Block>, mediaDir: File, play: (File) -> Unit) {
    for (block in blocks) {
        when (block) {
            is Block.Text -> MarkupText(block.markup, block.align, Modifier.fillMaxWidth())
            is Block.Image -> MediaImage(File(mediaDir, block.file), block.align)
            is Block.Audio -> {
                val file = File(mediaDir, block.file)
                FilledTonalIconButton(onClick = { play(file) }, enabled = file.isFile, modifier = Modifier.align(Alignment.CenterHorizontally)) {
                    Icon(Icons.AutoMirrored.Filled.VolumeUp, contentDescription = "Play ${block.file}")
                }
            }
            Block.Rule -> HorizontalDivider(Modifier.padding(vertical = 4.dp))
            is Block.Table -> Row(Modifier.align(Alignment.CenterHorizontally).horizontalScroll(rememberScrollState())) {
                Grid(block.rows)
            }
            is Block.Hint -> {
                var open by rememberSaveable(block) { mutableStateOf(false) }
                Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
                    TextButton(onClick = { open = !open }) {
                        Text(block.label)
                        Icon(if (open) Icons.Default.ExpandLess else Icons.Default.ExpandMore, contentDescription = null)
                    }
                    if (open) Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        CardBlocks(block.blocks, mediaDir, play)
                    }
                }
            }
        }
    }
}

/** A grid whose columns and rows size to their largest cell, like a GTK Grid. */
@Composable
private fun Grid(rows: List<List<String>>, modifier: Modifier = Modifier) {
    val columns = rows.maxOf { it.size }
    val gap = 18.dp
    val rowGap = 6.dp
    Layout(content = { for (row in rows) for (c in 0 until columns) MarkupText(row.getOrElse(c) { "" }, Align.Start) }, modifier = modifier) { measurables, _ ->
        val placeables = measurables.map { it.measure(Constraints()) }
        val widths = IntArray(columns) { c -> rows.indices.maxOf { r -> placeables[r * columns + c].width } }
        val heights = IntArray(rows.size) { r -> (0 until columns).maxOf { c -> placeables[r * columns + c].height } }
        val gx = gap.roundToPx()
        val gy = rowGap.roundToPx()
        layout(widths.sum() + gx * (columns - 1).coerceAtLeast(0), heights.sum() + gy * (rows.size - 1).coerceAtLeast(0)) {
            var y = 0
            for (r in rows.indices) {
                var x = 0
                for (c in 0 until columns) {
                    placeables[r * columns + c].placeRelative(x, y)
                    x += widths[c] + gx
                }
                y += heights[r] + gy
            }
        }
    }
}

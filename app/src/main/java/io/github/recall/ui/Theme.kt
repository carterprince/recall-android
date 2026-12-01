package io.github.recall.ui

import android.os.Build
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.compose.material3.dynamicLightColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext

// The app icon's blue, used where the system offers no dynamic colors.
private val Light = lightColorScheme(primary = Color(0xFF1C71D8), onPrimary = Color.White, primaryContainer = Color(0xFFD6E4FF),
    onPrimaryContainer = Color(0xFF001B3E), secondary = Color(0xFF555F71), tertiary = Color(0xFFE66100))
private val Dark = darkColorScheme(primary = Color(0xFF99C1F1), onPrimary = Color(0xFF002F65), primaryContainer = Color(0xFF00458E),
    onPrimaryContainer = Color(0xFFD6E4FF), secondary = Color(0xFFBDC7DC), tertiary = Color(0xFFFFB68B),
    background = Color(0xFF121316), surface = Color(0xFF121316))

/** The desktop's yellow "in progress" badge. */
@Composable
fun badgeColors(): Pair<Color, Color> =
    if (isSystemInDarkTheme()) Color(0xFF4A3F0E) to Color(0xFFF8E45C) else Color(0xFFFDF1B8) to Color(0xFF6E5700)

@Composable
fun RecallTheme(content: @Composable () -> Unit) {
    val dark = isSystemInDarkTheme()
    val context = LocalContext.current
    val colors = when {
        Build.VERSION.SDK_INT >= Build.VERSION_CODES.S -> if (dark) dynamicDarkColorScheme(context) else dynamicLightColorScheme(context)
        dark -> Dark
        else -> Light
    }
    MaterialTheme(colorScheme = colors, content = content)
}

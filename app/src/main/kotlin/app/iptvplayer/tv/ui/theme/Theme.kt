package app.iptvplayer.tv.ui.theme

import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.graphics.Color
import androidx.tv.material3.LocalContentColor
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.darkColorScheme

private val Colors = darkColorScheme(
    primary = Color(0xFFE14BEA),
    onPrimary = Color(0xFF23002A),
    primaryContainer = Color(0xFF6B1477),
    onPrimaryContainer = Color(0xFFFFD6FA),
    background = Color(0xFF0B0B12),
    onBackground = Color(0xFFF3F1F7),
    surface = Color(0xFF14141E),
    onSurface = Color(0xFFF3F1F7),
    surfaceVariant = Color(0xFF232331),
    onSurfaceVariant = Color(0xFFB9B5C6),
    // Fokusrahmen der TV-Karten, muss aus drei Metern erkennbar sein.
    border = Color(0xFFF3F1F7),
)

@Composable
fun AppTheme(content: @Composable () -> Unit) {
    MaterialTheme(colorScheme = Colors) {
        CompositionLocalProvider(LocalContentColor provides Colors.onBackground, content = content)
    }
}

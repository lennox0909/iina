package io.iina.android.ui.theme

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color

private val IinaDarkColorScheme = darkColorScheme(
    primary = Color(0xFF5AA9FF),
    onPrimary = Color(0xFF061627),
    secondary = Color(0xFF8BB8E8),
    background = Color(0xFF0F1115),
    onBackground = Color(0xFFF2F4F8),
    surface = Color(0xFF171A21),
    onSurface = Color(0xFFF2F4F8),
    surfaceVariant = Color(0xFF222732),
    onSurfaceVariant = Color(0xFFA7B0C0),
    outline = Color(0xFF333B4B)
)

@Composable
fun IinaTheme(content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = IinaDarkColorScheme,
        content = content
    )
}

package dev.vantara.servicebook.ui

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color

private val Red = Color(0xFFB3122E)
private val RedLight = Color(0xFFFF5A6E)

private val Light = lightColorScheme(
    primary = Red, onPrimary = Color.White,
    primaryContainer = Color(0xFFFFDADC), onPrimaryContainer = Color(0xFF40000A),
    secondary = Color(0xFF5B6470), secondaryContainer = Color(0xFFE3E7EC),
    background = Color(0xFFF6F7F9), surface = Color.White, surfaceVariant = Color(0xFFEEF0F3),
)
private val Dark = darkColorScheme(
    primary = RedLight, onPrimary = Color(0xFF3B0009),
    primaryContainer = Color(0xFF7A0A1F), onPrimaryContainer = Color(0xFFFFDADC),
    secondary = Color(0xFF9AA4B0), secondaryContainer = Color(0xFF2E3640),
    background = Color(0xFF101418), surface = Color(0xFF15191E), surfaceVariant = Color(0xFF1F252C),
)

@Composable
fun ServiceBookTheme(content: @Composable () -> Unit) {
    MaterialTheme(colorScheme = if (isSystemInDarkTheme()) Dark else Light, content = content)
}

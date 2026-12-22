package com.gravityassist.app.ui.theme

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color

val ObsidianBg = Color(0xFF0B0F1A)
val SurfaceCard = Color(0xFF131A2B)
val SurfaceElevated = Color(0xFF1C253B)
val ElectricBlue = Color(0xFF5EB1FF)
val CosmicViolet = Color(0xFFA78BFA)
val MintSuccess = Color(0xFF34D399)
val CoralError = Color(0xFFF87171)
val TextPrimary = Color(0xFFF1F5F9)
val TextMuted = Color(0xFF94A3B8)

private val GravityDarkScheme = darkColorScheme(
    primary = ElectricBlue,
    onPrimary = Color(0xFF061626),
    secondary = CosmicViolet,
    onSecondary = Color(0xFF140A29),
    background = ObsidianBg,
    onBackground = TextPrimary,
    surface = SurfaceCard,
    onSurface = TextPrimary,
    surfaceVariant = SurfaceElevated,
    onSurfaceVariant = TextMuted,
    error = CoralError,
    onError = Color(0xFF2B0808)
)

@Composable
fun GravityAssistTheme(content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = GravityDarkScheme,
        content = content
    )
}

package com.raystatic.captionsstudio.ui.theme

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color

val ObsidianBg = Color(0xFF0B0D12)
val StudioSurface = Color(0xFF141720)
val StudioSurfaceElevated = Color(0xFF1D2230)
val ElectricYellow = Color(0xFFFFD600)
val OnYellow = Color(0xFF111216)
val SoftWhite = Color(0xFFF3F5FA)
val MutedText = Color(0xFF9AA3B8)

private val StudioColorScheme = darkColorScheme(
    primary = ElectricYellow,
    onPrimary = OnYellow,
    secondary = Color(0xFFFFB733),
    onSecondary = OnYellow,
    background = ObsidianBg,
    onBackground = SoftWhite,
    surface = StudioSurface,
    onSurface = SoftWhite,
    surfaceVariant = StudioSurfaceElevated,
    onSurfaceVariant = MutedText,
    outline = Color(0xFF2B3142),
)

@Composable
fun CaptionsStudioTheme(content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = StudioColorScheme,
        content = content,
    )
}

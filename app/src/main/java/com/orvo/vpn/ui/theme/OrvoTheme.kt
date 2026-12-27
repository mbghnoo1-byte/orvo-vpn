package com.orvo.vpn.ui.theme

import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color

object OrvoColors {
    val Background = Color(0xFF050B14)
    val Surface = Color(0xFF0B172A)
    val Modal = Color(0xFF0F2038)
    val Border = Color(0xFF152C4A)
    val Accent = Color(0xFF0EA5E9)
    val AccentDark = Color(0xFF0891B2)
    val Glow = Color(0xFF22D3EE)
    val Connected = Color(0xFF10B981)
    val Connecting = Color(0xFF38BDF8)
    val Disconnected = Color(0xFF64748B)
    val Error = Color(0xFFF43F5E)
    val Text = Color(0xFFF1F5F9)
    val SecondaryText = Color(0xFF94A3B8)
}

private val DarkScheme = darkColorScheme(
    primary = OrvoColors.Accent,
    secondary = OrvoColors.AccentDark,
    background = OrvoColors.Background,
    surface = OrvoColors.Surface,
    surfaceVariant = OrvoColors.Modal,
    outline = OrvoColors.Border,
    onPrimary = Color.White,
    onBackground = OrvoColors.Text,
    onSurface = OrvoColors.Text,
    onSurfaceVariant = OrvoColors.SecondaryText,
    error = OrvoColors.Error
)

@Composable
fun OrvoTheme(content: @Composable () -> Unit) {
    MaterialTheme(colorScheme = DarkScheme, content = content)
}

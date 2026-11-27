package com.crisptype.android

import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color

data class CrispPalette(
    val isDark: Boolean,
    val appBg: Color,
    val panelBg: Color,
    val surface: Color,
    val surfaceMuted: Color,
    val navActive: Color,
    val border: Color,
    val borderSubtle: Color,
    val text: Color,
    val textSecondary: Color,
    val textMuted: Color,
    val primaryBtn: Color,
    val primaryBtnText: Color,
    val accent: Color,
    val accentSoft: Color,
    val chipFillerBg: Color,
    val chipFillerText: Color,
    val chipCorrectionBg: Color,
    val chipCorrectionText: Color,
    val keycapBg: Color,
    val keycapBorder: Color,
    val keycapText: Color,
    val error: Color,
)

val LightCrispPalette = CrispPalette(
    isDark = false,
    appBg = Color(0xFFF4F3EE),
    panelBg = Color(0xFFFAFAF8),
    surface = Color(0xFFFFFFFF),
    surfaceMuted = Color(0xFFF6F5F0),
    navActive = Color(0xFFECEAE4),
    border = Color(0xFFE8E6E0),
    borderSubtle = Color(0xFFEFECE6),
    text = Color(0xFF1C1C1C),
    textSecondary = Color(0xFF5C5954),
    textMuted = Color(0xFF848079),
    primaryBtn = Color(0xFF1A1A1A),
    primaryBtnText = Color(0xFFFFFFFF),
    accent = Color(0xFF7C4DDB),
    accentSoft = Color(0xFFEFE8FC),
    chipFillerBg = Color(0xFFE6E0FB),
    chipFillerText = Color(0xFF5B3FD6),
    chipCorrectionBg = Color(0xFFFDE3D3),
    chipCorrectionText = Color(0xFFC4571C),
    keycapBg = Color(0xFFF49D4D),
    keycapBorder = Color(0xFF2A2520),
    keycapText = Color(0xFF1C1C1C),
    error = Color(0xFFDC2626),
)

val DarkCrispPalette = CrispPalette(
    isDark = true,
    appBg = Color(0xFF121211),
    panelBg = Color(0xFF191917),
    surface = Color(0xFF20201D),
    surfaceMuted = Color(0xFF242420),
    navActive = Color(0xFF272723),
    border = Color(0xFF2F2E2A),
    borderSubtle = Color(0xFF2A2925),
    text = Color(0xFFF2F1EC),
    textSecondary = Color(0xFFB4B0A8),
    textMuted = Color(0xFF86827A),
    primaryBtn = Color(0xFFF2F1EC),
    primaryBtnText = Color(0xFF161614),
    accent = Color(0xFF9B74F2),
    accentSoft = Color(0xFF2D2345),
    chipFillerBg = Color(0xFF2D2349),
    chipFillerText = Color(0xFFC7B5FB),
    chipCorrectionBg = Color(0xFF3D2518),
    chipCorrectionText = Color(0xFFF6A87B),
    keycapBg = Color(0xFFE68A3E),
    keycapBorder = Color(0xFFF5CBA3),
    keycapText = Color(0xFF181411),
    error = Color(0xFFF87171),
)

object CrispBanners {
    val dictation = Brush.linearGradient(
        listOf(Color(0xFF16313E), Color(0xFF244C5C), Color(0xFF8C512B), Color(0xFF3E1A12))
    )
    val dictionary = Brush.linearGradient(
        listOf(Color(0xFF271B17), Color(0xFF4A2A1C), Color(0xFF8D4F2B), Color(0xFF57311D))
    )
    val style = Brush.linearGradient(
        listOf(Color(0xFF423A61), Color(0xFF6B5387), Color(0xFF9C543A))
    )
}

package com.lyricpulse.shared.ui.theme

import androidx.compose.ui.graphics.Color

data class VisualizerTheme(
    val id: String,
    val displayName: String,
    val canvasBackground: Color,
    val surfaceColor: Color,
    val primaryAccent: Color,
    val secondaryAccent: Color,
    val glowColor: Color,
    val lyricActiveColor: Color,
    val lyricInactiveColor: Color
)

object VisualizerThemes {
    val NcsElectricCyan = VisualizerTheme(
        id = "ncs_electric_cyan",
        displayName = "NCS Electric Cyan",
        canvasBackground = Color(0xFF060911),
        surfaceColor = Color(0xFF101726),
        primaryAccent = Color(0xFF38BDF8),
        secondaryAccent = Color(0xFF2563EB),
        glowColor = Color(0xFF7DD3FC),
        lyricActiveColor = Color(0xFFF8FAFC),
        lyricInactiveColor = Color(0xFF7A8BA6)
    )

    val NocturnalAmber = VisualizerTheme(
        id = "nocturnal_amber",
        displayName = "Nocturnal Amber",
        canvasBackground = Color(0xFF090B10),
        surfaceColor = Color(0xFF141822),
        primaryAccent = Color(0xFFF59E0B),
        secondaryAccent = Color(0xFFD97706),
        glowColor = Color(0xFFFCD34D),
        lyricActiveColor = Color(0xFFFAFAFA),
        lyricInactiveColor = Color(0xFF838996)
    )

    val CrimsonPulse = VisualizerTheme(
        id = "crimson_pulse",
        displayName = "Crimson Pulse",
        canvasBackground = Color(0xFF0B070A),
        surfaceColor = Color(0xFF1A1016),
        primaryAccent = Color(0xFFF43F5E),
        secondaryAccent = Color(0xFFE11D48),
        glowColor = Color(0xFFFDA4AF),
        lyricActiveColor = Color(0xFFFFF1F2),
        lyricInactiveColor = Color(0xFF967A82)
    )

    val EmeraldAurora = VisualizerTheme(
        id = "emerald_aurora",
        displayName = "Emerald Aurora",
        canvasBackground = Color(0xFF050C0B),
        surfaceColor = Color(0xFF0E1D1A),
        primaryAccent = Color(0xFF10B981),
        secondaryAccent = Color(0xFF06B6D4),
        glowColor = Color(0xFF6EE7B7),
        lyricActiveColor = Color(0xFFF0FDF4),
        lyricInactiveColor = Color(0xFF6E8E85)
    )

    val OledMonochrome = VisualizerTheme(
        id = "oled_monochrome",
        displayName = "Pure OLED Monochrome",
        canvasBackground = Color(0xFF000000),
        surfaceColor = Color(0xFF0E0E10),
        primaryAccent = Color(0xFFFFFFFF),
        secondaryAccent = Color(0xFFA1A1AA),
        glowColor = Color(0xFFE4E4E7),
        lyricActiveColor = Color(0xFFFFFFFF),
        lyricInactiveColor = Color(0xFF6E6E77)
    )

    val all: List<VisualizerTheme> = listOf(
        NcsElectricCyan,
        NocturnalAmber,
        CrimsonPulse,
        EmeraldAurora,
        OledMonochrome
    )

    fun byId(id: String): VisualizerTheme =
        all.firstOrNull { it.id == id } ?: NcsElectricCyan
}

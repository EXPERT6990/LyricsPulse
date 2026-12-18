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
    val lyricInactiveColor: Color,
    val accentGradientColors: List<Color> = listOf(primaryAccent, secondaryAccent, glowColor, primaryAccent)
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
        lyricInactiveColor = Color(0xFF7A8BA6),
        accentGradientColors = listOf(
            Color(0xFF38BDF8),
            Color(0xFF2563EB),
            Color(0xFF7DD3FC),
            Color(0xFF38BDF8)
        )
    )

    val NcsEmeraldGlow = VisualizerTheme(
        id = "emerald_aurora",
        displayName = "NCS Emerald Neon",
        canvasBackground = Color(0xFF050C0B),
        surfaceColor = Color(0xFF0E1D1A),
        primaryAccent = Color(0xFF22C55E),
        secondaryAccent = Color(0xFF10B981),
        glowColor = Color(0xFF86EFAC),
        lyricActiveColor = Color(0xFFF0FDF4),
        lyricInactiveColor = Color(0xFF6E8E85),
        accentGradientColors = listOf(
            Color(0xFF22C55E),
            Color(0xFF10B981),
            Color(0xFF86EFAC),
            Color(0xFF22C55E)
        )
    )

    val GoogleRainbow = VisualizerTheme(
        id = "google_rainbow",
        displayName = "Google Rainbow",
        canvasBackground = Color(0xFF080A0F),
        surfaceColor = Color(0xFF141821),
        primaryAccent = Color(0xFF4285F4),
        secondaryAccent = Color(0xFFEA4335),
        glowColor = Color(0xFFFBBC05),
        lyricActiveColor = Color(0xFFFFFFFF),
        lyricInactiveColor = Color(0xFF8E95A5),
        accentGradientColors = listOf(
            Color(0xFF4285F4), // Blue
            Color(0xFFEA4335), // Red
            Color(0xFFFBBC05), // Yellow
            Color(0xFF34A853), // Green
            Color(0xFF4285F4)
        )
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
        NcsEmeraldGlow,
        GoogleRainbow,
        NocturnalAmber,
        CrimsonPulse,
        OledMonochrome
    )

    fun byId(id: String): VisualizerTheme =
        all.firstOrNull { it.id == id } ?: NcsElectricCyan

    fun resolveEdgePalette(
        theme: VisualizerTheme,
        colorMode: com.lyricpulse.shared.model.EdgeColorMode,
        customColorArgb: Long,
        timeSec: Float,
        colorSpeed: Float
    ): List<Color> {
        return when (colorMode) {
            com.lyricpulse.shared.model.EdgeColorMode.THEME -> theme.accentGradientColors
            com.lyricpulse.shared.model.EdgeColorMode.RGB_CYCLE -> {
                val baseHue = ((timeSec * colorSpeed * 95f) % 360f + 360f) % 360f
                listOf(
                    Color.hsv(baseHue, 0.95f, 1f),
                    Color.hsv((baseHue + 120f) % 360f, 0.95f, 1f),
                    Color.hsv((baseHue + 240f) % 360f, 0.95f, 1f),
                    Color.hsv(baseHue, 0.95f, 1f)
                )
            }
            com.lyricpulse.shared.model.EdgeColorMode.RAINBOW_FLOW -> {
                val shift = ((timeSec * colorSpeed * 55f) % 360f + 360f) % 360f
                val stops = 7
                List(stops + 1) { idx ->
                    val hue = (shift + (idx % stops) * (360f / stops)) % 360f
                    Color.hsv(hue, 0.96f, 1f)
                }
            }
            com.lyricpulse.shared.model.EdgeColorMode.CUSTOM_RGB -> {
                val base = Color(customColorArgb.toInt())
                val bright = Color(
                    red = (base.red * 0.65f + 0.35f).coerceIn(0f, 1f),
                    green = (base.green * 0.65f + 0.35f).coerceIn(0f, 1f),
                    blue = (base.blue * 0.65f + 0.35f).coerceIn(0f, 1f),
                    alpha = 1f
                )
                val deep = Color(
                    red = (base.red * 0.62f).coerceIn(0f, 1f),
                    green = (base.green * 0.62f).coerceIn(0f, 1f),
                    blue = (base.blue * 0.62f).coerceIn(0f, 1f),
                    alpha = 1f
                )
                listOf(base, bright, deep, base)
            }
        }
    }
}

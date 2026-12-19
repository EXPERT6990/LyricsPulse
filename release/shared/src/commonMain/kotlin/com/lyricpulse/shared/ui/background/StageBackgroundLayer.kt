package com.lyricpulse.shared.ui.background

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.blur
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.unit.dp
import coil3.compose.AsyncImage
import com.lyricpulse.shared.model.BackgroundStyle
import com.lyricpulse.shared.model.StagePreferences
import com.lyricpulse.shared.ui.theme.VisualizerTheme

@Composable
fun StageBackgroundLayer(
    preferences: StagePreferences,
    theme: VisualizerTheme,
    artworkUrl: String?,
    timeSec: Float,
    bassEnergy: Float,
    isAodMode: Boolean,
    modifier: Modifier = Modifier
) {
    if (isAodMode || preferences.backgroundStyle == BackgroundStyle.OLED_PURE_BLACK) {
        Box(modifier = modifier.fillMaxSize().background(Color.Black))
        return
    }

    val liquidController = rememberLiquidCrystalController()

    Box(modifier = modifier.fillMaxSize().background(theme.canvasBackground)) {
        // Base Liquid Crystal GPU Shader / animated gradient
        Canvas(modifier = Modifier.fillMaxSize()) {
            val brush = liquidController.buildBrush(
                size = size,
                timeSec = timeSec,
                bassEnergy = bassEnergy,
                baseColor = theme.canvasBackground,
                primaryColor = theme.primaryAccent,
                secondaryColor = theme.secondaryAccent
            )
            drawRect(brush = brush)
        }

        // Optional Song Artwork blur or Custom Image / GIF overlay
        when (preferences.backgroundStyle) {
            BackgroundStyle.SONG_ARTWORK_BLUR -> {
                if (!artworkUrl.isNullOrBlank()) {
                    AsyncImage(
                        model = artworkUrl,
                        contentDescription = "Song artwork backdrop",
                        contentScale = ContentScale.Crop,
                        modifier = Modifier
                            .fillMaxSize()
                            .blur(42.dp)
                            .alpha(0.45f + bassEnergy * 0.15f)
                    )
                }
            }
            BackgroundStyle.CUSTOM_IMAGE_OR_GIF -> {
                val customUri = preferences.customBackgroundUri
                if (!customUri.isNullOrBlank()) {
                    AsyncImage(
                        model = customUri,
                        contentDescription = "Custom background image or GIF",
                        contentScale = ContentScale.Crop,
                        modifier = Modifier
                            .fillMaxSize()
                            .alpha(0.55f)
                    )
                }
            }
            BackgroundStyle.THEME_GRADIENT,
            BackgroundStyle.OLED_PURE_BLACK -> Unit
        }

        // Contrast scrim ensuring crisp WCAG legibility for lyrics & visualizers
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(
                    Brush.verticalGradient(
                        colors = listOf(
                            Color.Black.copy(alpha = 0.52f),
                            Color.Black.copy(alpha = 0.34f),
                            Color.Black.copy(alpha = 0.64f)
                        )
                    )
                )
        )
    }
}

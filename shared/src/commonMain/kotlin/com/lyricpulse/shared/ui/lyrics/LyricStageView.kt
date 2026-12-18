package com.lyricpulse.shared.ui.lyrics

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.blur
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInParent
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.lyricpulse.shared.model.LyricFocusMode
import com.lyricpulse.shared.model.LyricLine
import com.lyricpulse.shared.model.LyricSyncType
import com.lyricpulse.shared.model.LyricTrack
import com.lyricpulse.shared.model.LyricVisualStyle
import com.lyricpulse.shared.model.VisualizerConfig
import com.lyricpulse.shared.sync.SyncSnapshot
import com.lyricpulse.shared.sync.WordSyncProgress
import com.lyricpulse.shared.ui.theme.VisualizerTheme
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.min

@Composable
fun LyricStageView(
    track: LyricTrack?,
    snapshot: SyncSnapshot,
    lyricStyle: LyricVisualStyle,
    lyricFocusMode: LyricFocusMode,
    visualizerConfig: VisualizerConfig,
    theme: VisualizerTheme,
    bassEnergy: Float,
    isAodMode: Boolean,
    onSelectLine: (LyricLine) -> Unit,
    modifier: Modifier = Modifier
) {
    if (track == null) {
        Box(modifier = modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                Text(
                    text = "Waiting for Now Playing",
                    color = theme.lyricActiveColor.copy(alpha = 0.9f),
                    fontSize = 22.sp,
                    fontWeight = FontWeight.SemiBold,
                    textAlign = TextAlign.Center
                )
                Spacer(modifier = Modifier.height(8.dp))
                Text(
                    text = "Tap anywhere to load a track, refresh Now Playing, or customize the stage",
                    color = theme.lyricInactiveColor,
                    fontSize = 14.sp,
                    textAlign = TextAlign.Center,
                    modifier = Modifier.padding(horizontal = 32.dp)
                )
            }
        }
        return
    }

    if (track.syncType == LyricSyncType.INSTRUMENTAL || track.lines.isEmpty()) {
        Box(modifier = modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                Text(
                    text = track.title,
                    color = theme.lyricActiveColor,
                    fontSize = 24.sp,
                    fontWeight = FontWeight.Bold,
                    textAlign = TextAlign.Center
                )
                Spacer(modifier = Modifier.height(6.dp))
                Text(
                    text = "${track.artist} · Instrumental",
                    color = theme.lyricInactiveColor,
                    fontSize = 15.sp,
                    textAlign = TextAlign.Center
                )
            }
        }
        return
    }

    if (isAodMode) {
        val activeLine = snapshot.activeLine ?: track.lines.firstOrNull()
        val nextLine = track.lines.getOrNull((snapshot.activeLineIndex + 1).coerceAtLeast(0))
        Box(modifier = modifier.fillMaxSize().padding(horizontal = 28.dp), contentAlignment = Alignment.Center) {
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                if (activeLine != null) {
                    Text(
                        text = activeLine.text,
                        color = theme.lyricActiveColor.copy(alpha = 0.92f),
                        fontSize = 28.sp,
                        lineHeight = 36.sp,
                        fontWeight = FontWeight.SemiBold,
                        textAlign = TextAlign.Center
                    )
                }
                if (nextLine != null && nextLine.id != activeLine?.id) {
                    Spacer(modifier = Modifier.height(14.dp))
                    Text(
                        text = nextLine.text,
                        color = theme.lyricInactiveColor.copy(alpha = 0.5f),
                        fontSize = 18.sp,
                        textAlign = TextAlign.Center
                    )
                }
            }
        }
        return
    }

    val listState = rememberLazyListState()
    LaunchedEffect(snapshot.activeLineIndex) {
        val target = snapshot.activeLineIndex
        if (target >= 0 && target < track.lines.size) {
            listState.animateScrollToItem(index = target, scrollOffset = -220)
        }
    }

    BoxWithConstraints(modifier = modifier.fillMaxSize()) {
        val density = LocalDensity.current
        val stageWidthPx = with(density) { maxWidth.toPx() }
        val stageHeightPx = with(density) { maxHeight.toPx() }
        val circleCenterX = stageWidthPx * visualizerConfig.centerX.coerceIn(0.1f, 0.9f)
        val circleCenterY = stageHeightPx * visualizerConfig.centerY.coerceIn(0.1f, 0.9f)
        val circleRadiusPx = min(stageWidthPx, stageHeightPx) * 0.24f * visualizerConfig.scale.coerceIn(0.45f, 1.9f)

        LazyColumn(
            state = listState,
            contentPadding = PaddingValues(top = 180.dp, bottom = 220.dp, start = 24.dp, end = 24.dp),
            verticalArrangement = Arrangement.spacedBy(20.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            modifier = Modifier.fillMaxSize()
        ) {
            itemsIndexed(
                items = track.lines,
                key = { _, line -> line.id }
            ) { index, line ->
                val isActive = index == snapshot.activeLineIndex
                val distance = abs(index - snapshot.activeLineIndex.coerceAtLeast(0))

                LyricLineRow(
                    line = line,
                    isActive = isActive,
                    distanceFromActive = distance,
                    lineProgress = if (isActive) snapshot.lineProgress else 0f,
                    wordProgresses = if (isActive) snapshot.wordProgresses else emptyList(),
                    lyricStyle = lyricStyle,
                    lyricFocusMode = lyricFocusMode,
                    circleCenterX = circleCenterX,
                    circleCenterY = circleCenterY,
                    circleRadiusPx = circleRadiusPx,
                    theme = theme,
                    bassEnergy = bassEnergy,
                    onClick = { onSelectLine(line) }
                )
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun LyricLineRow(
    line: LyricLine,
    isActive: Boolean,
    distanceFromActive: Int,
    lineProgress: Float,
    wordProgresses: List<WordSyncProgress>,
    lyricStyle: LyricVisualStyle,
    lyricFocusMode: LyricFocusMode,
    circleCenterX: Float,
    circleCenterY: Float,
    circleRadiusPx: Float,
    theme: VisualizerTheme,
    bassEnergy: Float,
    onClick: () -> Unit
) {
    var rowCenterX by remember { mutableFloatStateOf(circleCenterX) }
    var rowCenterY by remember { mutableFloatStateOf(circleCenterY) }

    val (targetAlpha, targetBlurDp) = when (lyricFocusMode) {
        LyricFocusMode.INSIDE_ROUND_VISUALIZER -> {
            val radialDist = hypot(rowCenterX - circleCenterX, rowCenterY - circleCenterY)
            when {
                radialDist <= circleRadiusPx * 0.80f -> (if (isActive) 1f else 0.72f) to 0.dp
                radialDist <= circleRadiusPx * 1.12f -> 0.52f to 3.5.dp
                else -> 0.22f to 10.dp
            }
        }
        LyricFocusMode.SIMPMUSIC_DEPTH_BLUR -> {
            when {
                isActive -> 1f to 0.dp
                distanceFromActive == 1 -> 0.58f to 2.5.dp
                distanceFromActive == 2 -> 0.36f to 5.5.dp
                else -> 0.20f to 8.5.dp
            }
        }
        LyricFocusMode.STANDARD -> {
            val alpha = when {
                isActive -> 1f
                distanceFromActive == 1 -> 0.58f
                distanceFromActive == 2 -> 0.36f
                else -> 0.22f
            }
            alpha to 0.dp
        }
    }

    val animatedAlpha by animateFloatAsState(
        targetValue = targetAlpha,
        animationSpec = tween(durationMillis = 220, easing = FastOutSlowInEasing)
    )
    val animatedBlur: Dp by animateDpAsState(
        targetValue = targetBlurDp,
        animationSpec = tween(durationMillis = 240, easing = FastOutSlowInEasing)
    )
    val animatedScale by animateFloatAsState(
        targetValue = if (isActive) 1.05f + (bassEnergy * 0.02f) else 0.96f,
        animationSpec = spring(stiffness = Spring.StiffnessMediumLow, dampingRatio = 0.82f)
    )

    val containerModifier = if (isActive && lyricStyle == LyricVisualStyle.LIQUID_CRYSTAL) {
        val shape = RoundedCornerShape(24.dp)
        Modifier
            .fillMaxWidth(0.94f)
            .clip(shape)
            .background(
                brush = Brush.horizontalGradient(
                    colors = listOf(
                        Color(0xFF0E1016).copy(alpha = 0.56f),
                        theme.primaryAccent.copy(alpha = 0.20f + lineProgress * 0.14f),
                        Color(0xFF0E1016).copy(alpha = 0.56f)
                    )
                ),
                shape = shape
            )
            .border(
                width = 1.dp,
                brush = Brush.linearGradient(
                    colors = listOf(
                        Color.White.copy(alpha = 0.42f),
                        theme.glowColor.copy(alpha = 0.24f),
                        Color.White.copy(alpha = 0.08f)
                    )
                ),
                shape = shape
            )
            .padding(horizontal = 20.dp, vertical = 14.dp)
    } else {
        Modifier
            .fillMaxWidth(0.94f)
            .padding(horizontal = 12.dp, vertical = 6.dp)
    }

    Box(
        contentAlignment = Alignment.Center,
        modifier = containerModifier
            .onGloballyPositioned { coords ->
                val pos = coords.positionInParent()
                rowCenterX = pos.x + coords.size.width / 2f
                rowCenterY = pos.y + coords.size.height / 2f
            }
            .graphicsLayer {
                scaleX = animatedScale
                scaleY = animatedScale
            }
            .then(if (animatedBlur > 0.2.dp) Modifier.blur(animatedBlur) else Modifier)
            .alpha(animatedAlpha)
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
                onClick = onClick
            )
    ) {
        if (isActive && wordProgresses.isNotEmpty()) {
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally),
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                wordProgresses.forEach { wp ->
                    KineticWordToken(
                        wordProgress = wp,
                        lyricStyle = lyricStyle,
                        theme = theme
                    )
                }
            }
        } else {
            Text(
                text = line.text,
                color = if (isActive) theme.lyricActiveColor else theme.lyricInactiveColor,
                fontSize = if (isActive) 28.sp else 21.sp,
                lineHeight = if (isActive) 36.sp else 28.sp,
                fontWeight = if (isActive) FontWeight.Bold else FontWeight.Medium,
                textAlign = TextAlign.Center
            )
        }
    }
}

@Composable
private fun KineticWordToken(
    wordProgress: WordSyncProgress,
    lyricStyle: LyricVisualStyle,
    theme: VisualizerTheme
) {
    val activeFactor = when {
        wordProgress.isActive -> wordProgress.progress.coerceIn(0.2f, 1f)
        wordProgress.isPassed -> 1f
        else -> 0f
    }

    val targetOffsetY = when (lyricStyle) {
        LyricVisualStyle.DYNAMIC_RAISING -> if (wordProgress.isActive) (-7).dp else if (wordProgress.isPassed) (-2).dp else 2.dp
        LyricVisualStyle.LIQUID_CRYSTAL -> if (wordProgress.isActive) (-3).dp else 0.dp
        LyricVisualStyle.POPPING_UP -> if (wordProgress.isActive) (-5).dp else 0.dp
        LyricVisualStyle.CLASSIC_HIGHLIGHT -> 0.dp
    }
    val offsetY by animateDpAsState(
        targetValue = targetOffsetY,
        animationSpec = spring(stiffness = Spring.StiffnessMedium, dampingRatio = 0.72f)
    )

    val targetScale = when (lyricStyle) {
        LyricVisualStyle.POPPING_UP -> if (wordProgress.isActive) 1.18f else if (wordProgress.isPassed) 1.03f else 0.97f
        LyricVisualStyle.DYNAMIC_RAISING -> if (wordProgress.isActive) 1.10f else 1.0f
        LyricVisualStyle.LIQUID_CRYSTAL -> if (wordProgress.isActive) 1.08f else 1.0f
        LyricVisualStyle.CLASSIC_HIGHLIGHT -> 1.0f
    }
    val wordScale by animateFloatAsState(
        targetValue = targetScale,
        animationSpec = spring(stiffness = Spring.StiffnessMedium, dampingRatio = 0.68f)
    )

    val targetColor = when {
        wordProgress.isActive && lyricStyle == LyricVisualStyle.LIQUID_CRYSTAL -> Color.White
        wordProgress.isActive -> theme.primaryAccent
        wordProgress.isPassed -> theme.lyricActiveColor
        else -> theme.lyricInactiveColor.copy(alpha = 0.55f)
    }
    val wordColor by animateColorAsState(
        targetValue = targetColor,
        animationSpec = tween(durationMillis = 120)
    )

    Text(
        text = wordProgress.word.text,
        color = wordColor,
        fontSize = 28.sp,
        lineHeight = 36.sp,
        fontWeight = if (activeFactor > 0f) FontWeight.Bold else FontWeight.Medium,
        modifier = Modifier.graphicsLayer {
            translationY = offsetY.toPx()
            scaleX = wordScale
            scaleY = wordScale
        }
    )
}

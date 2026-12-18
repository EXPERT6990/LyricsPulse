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
import androidx.compose.foundation.gestures.animateScrollBy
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
import androidx.compose.foundation.layout.widthIn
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
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.blur
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.onGloballyPositioned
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
import com.lyricpulse.shared.model.LyricWord
import com.lyricpulse.shared.model.VisualizerConfig
import com.lyricpulse.shared.sync.SyncSnapshot
import com.lyricpulse.shared.sync.WordSyncProgress
import com.lyricpulse.shared.ui.theme.VisualizerTheme
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.min
import kotlin.math.sin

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
                    color = theme.lyricActiveColor.copy(alpha = if (isAodMode) 0.78f else 0.9f),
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
                    color = theme.lyricActiveColor.copy(alpha = if (isAodMode) 0.85f else 1f),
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

    val listState = rememberLazyListState()
    var stageOriginX by remember { mutableFloatStateOf(0f) }
    var stageOriginY by remember { mutableFloatStateOf(0f) }

    BoxWithConstraints(
        modifier = modifier
            .fillMaxSize()
            .onGloballyPositioned { coords ->
                val bounds = coords.boundsInWindow()
                stageOriginX = bounds.left
                stageOriginY = bounds.top
            }
    ) {
        val density = LocalDensity.current
        val stageWidthPx = with(density) { maxWidth.toPx() }
        val stageHeightPx = with(density) { maxHeight.toPx() }
        val circleCenterX = stageWidthPx * visualizerConfig.centerX.coerceIn(0.1f, 0.9f)
        val circleCenterY = stageHeightPx * visualizerConfig.centerY.coerceIn(0.1f, 0.9f)
        val circleRadiusPx = min(stageWidthPx, stageHeightPx) * 0.24f * visualizerConfig.scale.coerceIn(0.45f, 1.9f)
        val circleDiameterDp = with(density) { (circleRadiusPx * 2f).toDp() }
        val isInsideRound = lyricFocusMode == LyricFocusMode.INSIDE_ROUND_VISUALIZER

        val targetCenterY = if (isInsideRound) circleCenterY else stageHeightPx * 0.43f

        LaunchedEffect(track.id, snapshot.activeLineIndex, lyricFocusMode, circleCenterY) {
            if (track.lines.isEmpty()) return@LaunchedEffect
            val target = snapshot.activeLineIndex.coerceIn(0, track.lines.lastIndex)

            var visible = listState.layoutInfo.visibleItemsInfo.find { it.index == target }
            if (visible == null) {
                listState.scrollToItem(index = target)
                withFrameNanos { }
                visible = listState.layoutInfo.visibleItemsInfo.find { it.index == target }
            }

            if (visible != null) {
                val itemCenterInViewport = visible.offset - listState.layoutInfo.viewportStartOffset + visible.size / 2f
                val delta = itemCenterInViewport - targetCenterY
                if (abs(delta) > 3f) {
                    listState.animateScrollBy(
                        value = delta,
                        animationSpec = tween(durationMillis = 320, easing = FastOutSlowInEasing)
                    )
                }
            }
        }

        val topPadding = if (isInsideRound) maxHeight * 0.85f else maxHeight * 0.43f
        val bottomPadding = if (isInsideRound) maxHeight * 0.85f else maxHeight * 0.54f

        LazyColumn(
            state = listState,
            contentPadding = PaddingValues(
                top = topPadding,
                bottom = bottomPadding,
                start = if (isInsideRound) 16.dp else 24.dp,
                end = if (isInsideRound) 16.dp else 24.dp
            ),
            verticalArrangement = Arrangement.spacedBy(if (isInsideRound) 14.dp else 22.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            modifier = Modifier.fillMaxSize()
        ) {
            itemsIndexed(
                items = track.lines,
                key = { _, line -> line.id }
            ) { index, line ->
                val isActive = index == snapshot.activeLineIndex
                val distance = abs(index - snapshot.activeLineIndex.coerceAtLeast(0))

                val effectiveWords = if (isActive) {
                    if (snapshot.wordProgresses.isNotEmpty()) {
                        snapshot.wordProgresses
                    } else {
                        synthesizeWordProgresses(line, snapshot.lineProgress)
                    }
                } else {
                    emptyList()
                }

                LyricLineRow(
                    line = line,
                    isActive = isActive,
                    distanceFromActive = distance,
                    lineProgress = if (isActive) snapshot.lineProgress else 0f,
                    wordProgresses = effectiveWords,
                    lyricStyle = lyricStyle,
                    lyricFocusMode = lyricFocusMode,
                    stageOriginX = stageOriginX,
                    stageOriginY = stageOriginY,
                    stageWidthPx = stageWidthPx,
                    circleCenterX = circleCenterX,
                    circleCenterY = circleCenterY,
                    circleRadiusPx = circleRadiusPx,
                    circleDiameterDp = circleDiameterDp,
                    theme = theme,
                    bassEnergy = bassEnergy,
                    isAodMode = isAodMode,
                    onClick = { onSelectLine(line) }
                )
            }
        }
    }
}

private fun synthesizeWordProgresses(line: LyricLine, lineProgress: Float): List<WordSyncProgress> {
    val tokens = line.text.split(Regex("""\s+""")).filter { it.isNotEmpty() }
    if (tokens.isEmpty()) return emptyList()
    val span = (line.endTimeMs - line.startTimeMs).coerceAtLeast(tokens.size * 120L)
    val clampedLineP = lineProgress.coerceIn(0f, 1f)
    val total = tokens.size.toFloat()

    return tokens.mapIndexed { idx, tok ->
        val startFrac = idx / total
        val endFrac = (idx + 1) / total
        val wordProgress = ((clampedLineP - startFrac) / (endFrac - startFrac)).coerceIn(0f, 1f)
        val wStart = line.startTimeMs + (startFrac * span).toLong()
        val wEnd = line.startTimeMs + (endFrac * span).toLong()
        WordSyncProgress(
            word = LyricWord(tok, wStart, wEnd, isInterpolated = true),
            progress = wordProgress,
            isActive = clampedLineP >= startFrac && clampedLineP <= endFrac,
            isPassed = clampedLineP > endFrac
        )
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
    stageOriginX: Float,
    stageOriginY: Float,
    stageWidthPx: Float,
    circleCenterX: Float,
    circleCenterY: Float,
    circleRadiusPx: Float,
    circleDiameterDp: Dp,
    theme: VisualizerTheme,
    bassEnergy: Float,
    isAodMode: Boolean,
    onClick: () -> Unit
) {
    var rowCenterX by remember { mutableFloatStateOf(circleCenterX) }
    var rowCenterY by remember { mutableFloatStateOf(circleCenterY) }
    val isInsideRound = lyricFocusMode == LyricFocusMode.INSIDE_ROUND_VISUALIZER

    val (rawAlpha, targetBlurDp) = when (lyricFocusMode) {
        LyricFocusMode.INSIDE_ROUND_VISUALIZER -> {
            val radialDist = hypot(rowCenterX - circleCenterX, rowCenterY - circleCenterY)
            when {
                isActive && radialDist <= circleRadiusPx * 0.85f -> 1f to 0.dp
                radialDist <= circleRadiusPx * 0.68f -> 0.82f to 0.dp
                radialDist <= circleRadiusPx * 1.04f -> 0.48f to 3.8.dp
                else -> 0.16f to 12.dp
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

    val targetAlpha = if (isAodMode) {
        rawAlpha * if (isActive) 0.94f else 0.72f
    } else {
        rawAlpha
    }

    val animatedAlpha by animateFloatAsState(
        targetValue = targetAlpha,
        animationSpec = tween(durationMillis = 200, easing = FastOutSlowInEasing)
    )
    val animatedBlur: Dp by animateDpAsState(
        targetValue = targetBlurDp,
        animationSpec = tween(durationMillis = 220, easing = FastOutSlowInEasing)
    )
    val animatedScale by animateFloatAsState(
        targetValue = if (isActive) 1.04f + (bassEnergy * 0.02f) else 0.96f,
        animationSpec = spring(stiffness = Spring.StiffnessMediumLow, dampingRatio = 0.82f)
    )

    val widthModifier = if (isInsideRound) {
        Modifier.widthIn(max = (circleDiameterDp * 0.84f).coerceAtLeast(140.dp))
    } else {
        Modifier.fillMaxWidth(0.94f)
    }

    val containerModifier = if (isActive && lyricStyle == LyricVisualStyle.LIQUID_CRYSTAL) {
        val shape = RoundedCornerShape(if (isInsideRound) 20.dp else 24.dp)
        widthModifier
            .clip(shape)
            .background(
                brush = Brush.horizontalGradient(
                    colors = listOf(
                        Color(0xFF0E1016).copy(alpha = if (isAodMode) 0.42f else 0.56f),
                        theme.primaryAccent.copy(alpha = 0.20f + lineProgress * 0.14f),
                        Color(0xFF0E1016).copy(alpha = if (isAodMode) 0.42f else 0.56f)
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
            .padding(
                horizontal = if (isInsideRound) 14.dp else 20.dp,
                vertical = if (isInsideRound) 10.dp else 14.dp
            )
    } else {
        val extraGravityHeadroom = if (isActive && lyricStyle == LyricVisualStyle.GRAVITY_TOSS) 18.dp else 0.dp
        widthModifier
            .padding(
                horizontal = if (isInsideRound) 8.dp else 12.dp,
                vertical = (if (isInsideRound) 4.dp else 6.dp) + extraGravityHeadroom
            )
    }

    val activeFontSize = if (isInsideRound) 22.sp else 28.sp
    val activeLineHeight = if (isInsideRound) 28.sp else 36.sp
    val inactiveFontSize = if (isInsideRound) 16.sp else 21.sp
    val inactiveLineHeight = if (isInsideRound) 22.sp else 28.sp
    val shiftX = if (isInsideRound) circleCenterX - (stageWidthPx / 2f) else 0f

    Box(
        contentAlignment = Alignment.Center,
        modifier = Modifier
            .graphicsLayer {
                clip = false
                translationX = shiftX
                scaleX = animatedScale
                scaleY = animatedScale
            }
            .onGloballyPositioned { coords ->
                val bounds = coords.boundsInWindow()
                rowCenterX = (bounds.left - stageOriginX) + bounds.width / 2f
                rowCenterY = (bounds.top - stageOriginY) + bounds.height / 2f
            }
            .then(containerModifier)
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
                horizontalArrangement = Arrangement.spacedBy(if (isInsideRound) 6.dp else 8.dp, Alignment.CenterHorizontally),
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                wordProgresses.forEach { wp ->
                    KineticWordToken(
                        wordProgress = wp,
                        lyricStyle = lyricStyle,
                        theme = theme,
                        fontSize = activeFontSize,
                        lineHeight = activeLineHeight
                    )
                }
            }
        } else {
            Text(
                text = line.text,
                color = if (isActive) theme.lyricActiveColor else theme.lyricInactiveColor,
                fontSize = if (isActive) activeFontSize else inactiveFontSize,
                lineHeight = if (isActive) activeLineHeight else inactiveLineHeight,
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
    theme: VisualizerTheme,
    fontSize: androidx.compose.ui.unit.TextUnit,
    lineHeight: androidx.compose.ui.unit.TextUnit
) {
    val activeFactor = when {
        wordProgress.isActive -> wordProgress.progress.coerceIn(0.2f, 1f)
        wordProgress.isPassed -> 1f
        else -> 0f
    }

    val gravityOffsetYDp: Float
    val gravityScale: Float
    val gravityTiltDeg: Float
    val gravityAlpha: Float
    if (lyricStyle == LyricVisualStyle.GRAVITY_TOSS) {
        when {
            wordProgress.isActive -> {
                val p = wordProgress.progress.coerceIn(0f, 1f)
                // Launched upward from below (+32dp) into a gravity-pulled parabolic arc (apex -44dp) back down to 0dp
                val fromBottom = (1f - p) * (1f - p) * 32f
                val parabolicApex = -54f * (4f * p * (1f - p))
                gravityOffsetYDp = fromBottom + parabolicApex
                gravityScale = 1.0f + 0.26f * sin(p * PI.toFloat())
                gravityTiltDeg = (0.45f - p) * -7.5f
                gravityAlpha = 0.55f + 0.45f * sin((p * 0.8f + 0.2f) * PI.toFloat()).coerceAtLeast(0.4f)
            }
            wordProgress.isPassed -> {
                gravityOffsetYDp = 0f
                gravityScale = 1.0f
                gravityTiltDeg = 0f
                gravityAlpha = 1.0f
            }
            else -> {
                gravityOffsetYDp = 30f
                gravityScale = 0.84f
                gravityTiltDeg = 3f
                gravityAlpha = 0.36f
            }
        }
    } else {
        gravityOffsetYDp = 0f
        gravityScale = 1.0f
        gravityTiltDeg = 0f
        gravityAlpha = 1.0f
    }

    val targetOffsetY = when (lyricStyle) {
        LyricVisualStyle.GRAVITY_TOSS -> gravityOffsetYDp.dp
        LyricVisualStyle.DYNAMIC_RAISING -> if (wordProgress.isActive) (-7).dp else if (wordProgress.isPassed) (-2).dp else 2.dp
        LyricVisualStyle.LIQUID_CRYSTAL -> if (wordProgress.isActive) (-3).dp else 0.dp
        LyricVisualStyle.POPPING_UP -> if (wordProgress.isActive) (-5).dp else 0.dp
        LyricVisualStyle.CLASSIC_HIGHLIGHT -> 0.dp
    }
    val animatedOffsetY by animateDpAsState(
        targetValue = targetOffsetY,
        animationSpec = spring(stiffness = Spring.StiffnessMedium, dampingRatio = 0.72f)
    )
    val effectiveOffsetY = if (lyricStyle == LyricVisualStyle.GRAVITY_TOSS) targetOffsetY else animatedOffsetY

    val targetScale = when (lyricStyle) {
        LyricVisualStyle.GRAVITY_TOSS -> gravityScale
        LyricVisualStyle.POPPING_UP -> if (wordProgress.isActive) 1.18f else if (wordProgress.isPassed) 1.03f else 0.97f
        LyricVisualStyle.DYNAMIC_RAISING -> if (wordProgress.isActive) 1.10f else 1.0f
        LyricVisualStyle.LIQUID_CRYSTAL -> if (wordProgress.isActive) 1.08f else 1.0f
        LyricVisualStyle.CLASSIC_HIGHLIGHT -> 1.0f
    }
    val animatedWordScale by animateFloatAsState(
        targetValue = targetScale,
        animationSpec = spring(stiffness = Spring.StiffnessMedium, dampingRatio = 0.68f)
    )
    val effectiveScale = if (lyricStyle == LyricVisualStyle.GRAVITY_TOSS) targetScale else animatedWordScale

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
        fontSize = fontSize,
        lineHeight = lineHeight,
        fontWeight = if (activeFactor > 0f) FontWeight.Bold else FontWeight.Medium,
        modifier = Modifier.graphicsLayer {
            translationY = effectiveOffsetY.toPx()
            scaleX = effectiveScale
            scaleY = effectiveScale
            rotationZ = gravityTiltDeg
            alpha = gravityAlpha
        }
    )
}

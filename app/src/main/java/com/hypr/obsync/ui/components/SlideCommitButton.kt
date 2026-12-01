package com.hypr.obsync.ui.components

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.horizontalDrag
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowForward
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChange
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import com.hypr.obsync.R
import com.hypr.obsync.feedback.FeedbackCue
import com.hypr.obsync.feedback.LocalTapticSoundEngine
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.launch
import kotlin.math.min
import kotlin.math.roundToInt

enum class SlideCommitPhase {
    IDLE,
    PENDING,
    DONE,
    ERROR,
}

private const val PAD_DP = 4f
private const val SQUASH_MAX = 0.08f
private const val SQUASH_DIV_DP = 110f
private const val LANDING_DIP = 0.028f

@Composable
fun SlideCommitButton(
    label: String,
    doneLabel: String,
    errorLabel: String,
    isPending: Boolean,
    isDone: Boolean,
    outcomeEvents: Flow<Boolean>,
    enabled: Boolean,
    onConfirm: () -> Unit,
    modifier: Modifier = Modifier,
    trackColor: Color = Color(0xFF262626),
    handleColor: Color = Color(0xFFF5F5F5),
    successColor: Color = Color(0xFF22C55E),
    dangerColor: Color = Color(0xFFE5484D),
    height: Dp = 60.dp,
    cornerRadius: Dp = 28.dp,
    holdErrorMs: Long = 1500L,
    progress: Float? = null,
    pendingLabelText: String? = null,
) {
    val feedback = LocalTapticSoundEngine.current
    val coroutineScope = rememberCoroutineScope()
    val density = LocalDensity.current

    var phase by remember {
        mutableStateOf(
            when {
                isDone -> SlideCommitPhase.DONE
                isPending -> SlideCommitPhase.PENDING
                else -> SlideCommitPhase.IDLE
            },
        )
    }
    var held by remember { mutableStateOf(false) }

    val xAnim = remember { Animatable(0f) }
    val anchorAnim = remember { Animatable(0f) }
    val pulseAnim = remember { Animatable(1f) }
    val shakeAnim = remember { Animatable(0f) }
    var travelPxState by remember { mutableFloatStateOf(1f) }

    val currentEnabled by rememberUpdatedState(enabled)
    val currentPhase by rememberUpdatedState(phase)
    val currentOnConfirm by rememberUpdatedState(onConfirm)

    val returnSpring = remember {
        spring<Float>(
            dampingRatio = 1f - 0.38f, // returnBounce = 0.38
            stiffness = 580f,
        )
    }
    val commitSpring = remember {
        spring<Float>(
            dampingRatio = Spring.DampingRatioNoBouncy,
            stiffness = 580f,
        )
    }

    LaunchedEffect(isPending, isDone) {
        when {
            isDone -> {
                if (phase != SlideCommitPhase.DONE) {
                    phase = SlideCommitPhase.DONE
                    val travel = travelPxState.coerceAtLeast(1f)
                    anchorAnim.snapTo(travel)
                    launch {
                        xAnim.animateTo(0f, commitSpring)
                    }
                    launch {
                        delay(100L)
                        pulseAnim.animateTo(1f - LANDING_DIP, tween(280, easing = FastOutSlowInEasing))
                        pulseAnim.animateTo(1f, tween(180, easing = FastOutSlowInEasing))
                    }
                }
            }

            isPending -> {
                phase = SlideCommitPhase.PENDING
                val travel = travelPxState.coerceAtLeast(1f)
                xAnim.snapTo(travel)
                anchorAnim.snapTo(0f)
            }

            !isPending && !isDone && phase == SlideCommitPhase.PENDING -> {
                // Pending finished without isDone -> wait for outcome event or return cleanly if none arrives.
            }
        }
    }

    LaunchedEffect(outcomeEvents) {
        outcomeEvents.collect { succeeded ->
            if (succeeded) {
                phase = SlideCommitPhase.DONE
                val travel = travelPxState.coerceAtLeast(1f)
                anchorAnim.snapTo(travel)
                launch {
                    xAnim.animateTo(0f, commitSpring)
                }
                launch {
                    delay(100L)
                    pulseAnim.animateTo(1f - LANDING_DIP, tween(280, easing = FastOutSlowInEasing))
                    pulseAnim.animateTo(1f, tween(180, easing = FastOutSlowInEasing))
                }
            } else {
                phase = SlideCommitPhase.ERROR
                feedback?.play(FeedbackCue.NUDGE)
                val shakeOffsets = listOf(-5f, 5f, -3f, 3f, -1f, 0f)
                launch {
                    for (dpOffset in shakeOffsets) {
                        shakeAnim.animateTo(
                            with(density) { dpOffset.dp.toPx() },
                            tween(durationMillis = 65, easing = FastOutSlowInEasing),
                        )
                    }
                }
                launch {
                    delay(300L)
                    if (!held) {
                        anchorAnim.snapTo(0f)
                        xAnim.animateTo(0f, returnSpring)
                    }
                }
                launch {
                    delay(holdErrorMs.coerceAtLeast(1500L))
                    if (phase == SlideCommitPhase.ERROR) {
                        phase = SlideCommitPhase.IDLE
                        anchorAnim.snapTo(0f)
                        xAnim.snapTo(0f)
                    }
                }
            }
        }
    }

    val clampedCornerRadius = (height / 2f).let { half ->
        if (cornerRadius > half) half else cornerRadius
    }
    val gripCornerRadius = (clampedCornerRadius - PAD_DP.dp).coerceAtLeast(0.dp)
    val trackShape = RoundedCornerShape(clampedCornerRadius)
    val gripShape = RoundedCornerShape(gripCornerRadius)

    val swellScale by animateFloatAsState(
        targetValue = if (held && phase == SlideCommitPhase.IDLE && enabled) 1.018f else 1f,
        animationSpec = tween(durationMillis = 120),
        label = "slide_commit_swell",
    )

    val capsuleBgColor by animateColorAsState(
        targetValue = when (phase) {
            SlideCommitPhase.DONE -> successColor
            SlideCommitPhase.ERROR -> dangerColor
            SlideCommitPhase.IDLE, SlideCommitPhase.PENDING -> handleColor
        },
        animationSpec = tween(durationMillis = 200),
        label = "slide_commit_capsule_color",
    )

    val capsuleContentColor = remember(capsuleBgColor) { contrastingContentColor(capsuleBgColor) }
    val trackContentColor = remember(trackColor) { contrastingContentColor(trackColor) }

    val progressFraction = (xAnim.value.coerceIn(0f, travelPxState) / travelPxState.coerceAtLeast(1f)).coerceIn(0f, 1f)
    val trackDisabledAlpha = if (enabled || phase != SlideCommitPhase.IDLE) 1f else 0.55f

    val defaultPendingLabel = stringResource(R.string.slide_cloning)
    val basePendingLabel = pendingLabelText?.takeIf { it.isNotBlank() } ?: defaultPendingLabel
    val pendingLabel = if (progress != null && progress.isFinite() && !basePendingLabel.contains('%')) {
        "$basePendingLabel ${(progress.coerceIn(0f, 1f) * 100f).roundToInt()}%"
    } else {
        basePendingLabel
    }
    BoxWithConstraints(
        modifier = modifier
            .fillMaxWidth()
            .height(height)
            .alpha(trackDisabledAlpha)
            .graphicsLayer {
                translationX = shakeAnim.value
                val totalScale = pulseAnim.value * swellScale
                scaleX = totalScale
                scaleY = totalScale
            }
            .clip(trackShape)
            .background(trackColor)
            .testTag("onboarding_primary_cta_button")
            .semantics {
                contentDescription = when (phase) {
                    SlideCommitPhase.IDLE -> label
                    SlideCommitPhase.PENDING -> pendingLabel
                    SlideCommitPhase.DONE -> doneLabel
                    SlideCommitPhase.ERROR -> errorLabel
                }
                progressBarRangeInfo = ProgressBarRangeInfo(
                    current = progressFraction,
                    range = 0f..1f,
                )
                if (enabled && phase == SlideCommitPhase.IDLE) {
                    onClick(label = label) {
                        phase = SlideCommitPhase.PENDING
                        coroutineScope.launch {
                            xAnim.snapTo(travelPxState)
                            anchorAnim.snapTo(0f)
                        }
                        feedback?.play(FeedbackCue.ROCKER)
                        onConfirm()
                        true
                    }
                }
            },
    ) {
        val padPx = with(density) { PAD_DP.dp.toPx() }
        val heightPx = with(density) { height.toPx() }
        val widthPx = with(density) { maxWidth.toPx() }
        val gripPx = (heightPx - padPx * 2f).coerceAtLeast(1f)
        val innerWidthPx = (widthPx - padPx * 2f).coerceAtLeast(gripPx + 1f)
        val travelPx = (innerWidthPx - gripPx).coerceAtLeast(1f)
        travelPxState = travelPx

        val seenPx = xAnim.value.coerceIn(0f, travelPx)
        val anchorSpanPx = (anchorAnim.value - seenPx).coerceIn(0f, travelPx)
        val capsuleWidthPx = (seenPx + gripPx + anchorSpanPx).coerceIn(gripPx, innerWidthPx)

        val squashRatio = 1f - min(
            SQUASH_MAX,
            ((-xAnim.value).coerceAtLeast(0f) / density.density) / SQUASH_DIV_DP,
        )

        val trackLabelAlpha = when (phase) {
            SlideCommitPhase.IDLE -> (1f - (seenPx / (travelPx * 0.55f))).coerceIn(0f, 1f)
            SlideCommitPhase.ERROR -> if (seenPx < travelPx * 0.35f) 1f else 0f
            SlideCommitPhase.PENDING, SlideCommitPhase.DONE -> 0f
        }
        val arrowAlpha = when (phase) {
            SlideCommitPhase.IDLE -> (1f - ((seenPx - travelPx * 0.55f) / (travelPx * 0.4f)).coerceIn(0f, 1f))
            SlideCommitPhase.ERROR -> if (seenPx < travelPx * 0.25f) 1f else 0f
            SlideCommitPhase.PENDING, SlideCommitPhase.DONE -> 0f
        }

        // Track background label (fades out as grip slides across)
        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(horizontal = height),
            contentAlignment = Alignment.Center,
        ) {
            Text(
                text = if (phase == SlideCommitPhase.ERROR) errorLabel else label,
                style = MaterialTheme.typography.titleMedium.copy(
                    fontWeight = FontWeight.SemiBold,
                ),
                color = if (phase == SlideCommitPhase.ERROR) {
                    dangerColor
                } else {
                    trackContentColor.copy(alpha = 0.92f)
                },
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.alpha(trackLabelAlpha),
            )
        }

        // Inner padded stage for the expanding/sliding handle capsule
        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(PAD_DP.dp)
                .clipToBounds()
                .pointerInput(travelPx) {
                    awaitEachGesture {
                        val down = awaitFirstDown(requireUnconsumed = false)
                        if (!currentEnabled ||
                            currentPhase == SlideCommitPhase.PENDING ||
                            currentPhase == SlideCommitPhase.DONE
                        ) {
                            return@awaitEachGesture
                        }

                        held = true
                        var totalDeltaX = xAnim.value
                        var velocityWindowStartMs = down.uptimeMillis
                        var velocityStartX = totalDeltaX
                        var lastX = totalDeltaX
                        var lastMs = down.uptimeMillis

                        if (currentPhase == SlideCommitPhase.ERROR) {
                            phase = SlideCommitPhase.IDLE
                            coroutineScope.launch { anchorAnim.snapTo(0f) }
                        }

                        val completed = horizontalDrag(down.id) { change ->
                            val dx = change.positionChange().x
                            change.consume()
                            totalDeltaX += dx
                            val now = change.uptimeMillis
                            if (now - velocityWindowStartMs > 90L) {
                                velocityWindowStartMs = lastMs
                                velocityStartX = lastX
                            }
                            lastX = totalDeltaX
                            lastMs = now

                            val resistance = if (totalDeltaX < 0f) totalDeltaX * 0.35f else totalDeltaX.coerceAtMost(travelPx)
                            coroutineScope.launch {
                                xAnim.snapTo(resistance)
                            }
                        }

                        held = false
                        val dtSec = ((lastMs - velocityWindowStartMs).coerceAtLeast(16L)) / 1000f
                        val velocityPxPerSec = (lastX - velocityStartX) / dtSec
                        val currentPos = xAnim.value.coerceIn(0f, travelPx)
                        val commitThreshold = if (velocityPxPerSec > 900f) 0.72f else 0.86f

                        if (completed && currentPos >= travelPx * commitThreshold) {
                            phase = SlideCommitPhase.PENDING
                            coroutineScope.launch {
                                xAnim.animateTo(
                                    travelPx,
                                    tween(durationMillis = 90, easing = FastOutSlowInEasing),
                                )
                            }
                            feedback?.play(FeedbackCue.ROCKER)
                            currentOnConfirm()
                        } else {
                            coroutineScope.launch {
                                xAnim.animateTo(
                                    targetValue = 0f,
                                    animationSpec = returnSpring,
                                    initialVelocity = velocityPxPerSec.coerceAtMost(0f),
                                )
                            }
                        }
                    }
                },
        ) {
            val capsuleWidthDp = with(density) { capsuleWidthPx.toDp() }
            val gripCenterOffsetPx = seenPx

            Box(
                modifier = Modifier
                    .width(capsuleWidthDp)
                    .fillMaxHeight()
                    .graphicsLayer {
                        transformOrigin = TransformOrigin(0f, 0.5f)
                        scaleX = squashRatio
                        scaleY = 1f / squashRatio
                    }
                    .clip(gripShape)
                    .background(capsuleBgColor),
                contentAlignment = Alignment.Center,
            ) {
                AnimatedContent(
                    targetState = phase,
                    transitionSpec = {
                        fadeIn(tween(150)) togetherWith fadeOut(tween(120))
                    },
                    label = "slide_commit_capsule_content",
                ) { activePhase ->
                    when (activePhase) {
                        SlideCommitPhase.IDLE -> {
                            // Keep arrow centered inside the sliding grip head [seenPx .. seenPx + gripPx]
                            Box(
                                modifier = Modifier.fillMaxSize(),
                                contentAlignment = Alignment.CenterStart,
                            ) {
                                Box(
                                    modifier = Modifier
                                        .offset { IntOffset(gripCenterOffsetPx.roundToInt(), 0) }
                                        .size(with(density) { gripPx.toDp() }),
                                    contentAlignment = Alignment.Center,
                                ) {
                                    Icon(
                                        imageVector = Icons.AutoMirrored.Rounded.ArrowForward,
                                        contentDescription = null,
                                        tint = capsuleContentColor,
                                        modifier = Modifier
                                            .size(22.dp)
                                            .alpha(arrowAlpha),
                                    )
                                }
                            }
                        }

                        SlideCommitPhase.PENDING -> {
                            Box(
                                modifier = Modifier
                                    .fillMaxSize()
                                    .padding(horizontal = 16.dp),
                                contentAlignment = Alignment.Center,
                            ) {
                                StatusMark(
                                    status = StatusMarkStatus.RUNNING,
                                    progress = progress,
                                    label = pendingLabel,
                                    color = capsuleContentColor,
                                    doneColor = capsuleContentColor,
                                    errorColor = capsuleContentColor,
                                    size = 20.dp,
                                    strokeWidth = 2.2.dp,
                                    textStyle = MaterialTheme.typography.titleMedium.copy(
                                        fontWeight = FontWeight.SemiBold,
                                    ),
                                    modifier = Modifier.testTag("onboarding_clone_progress_text"),
                                )
                            }
                        }

                        SlideCommitPhase.DONE -> {
                            Box(
                                modifier = Modifier
                                    .fillMaxSize()
                                    .padding(horizontal = 16.dp),
                                contentAlignment = Alignment.Center,
                            ) {
                                StatusMark(
                                    status = StatusMarkStatus.DONE,
                                    label = doneLabel,
                                    color = capsuleContentColor,
                                    doneColor = capsuleContentColor,
                                    errorColor = capsuleContentColor,
                                    size = 22.dp,
                                    strokeWidth = 2.3.dp,
                                    fillOpacity = 0.14f,
                                    strike = false,
                                    textStyle = MaterialTheme.typography.titleMedium.copy(
                                        fontWeight = FontWeight.SemiBold,
                                    ),
                                )
                            }
                        }

                        SlideCommitPhase.ERROR -> {
                            Box(
                                modifier = Modifier.fillMaxSize(),
                                contentAlignment = Alignment.CenterStart,
                            ) {
                                if (capsuleWidthPx > innerWidthPx * 0.72f) {
                                    Box(
                                        modifier = Modifier
                                            .fillMaxSize()
                                            .padding(horizontal = 16.dp),
                                        contentAlignment = Alignment.Center,
                                    ) {
                                        StatusMark(
                                            status = StatusMarkStatus.FAILED,
                                            label = errorLabel,
                                            color = capsuleContentColor,
                                            doneColor = capsuleContentColor,
                                            errorColor = capsuleContentColor,
                                            size = 21.dp,
                                            strokeWidth = 2.3.dp,
                                            fillOpacity = 0.14f,
                                            textStyle = MaterialTheme.typography.titleMedium.copy(
                                                fontWeight = FontWeight.SemiBold,
                                            ),
                                        )
                                    }
                                } else {
                                    Box(
                                        modifier = Modifier
                                            .offset { IntOffset(gripCenterOffsetPx.roundToInt(), 0) }
                                            .size(with(density) { gripPx.toDp() }),
                                        contentAlignment = Alignment.Center,
                                    ) {
                                        StatusMark(
                                            status = StatusMarkStatus.FAILED,
                                            color = capsuleContentColor,
                                            doneColor = capsuleContentColor,
                                            errorColor = capsuleContentColor,
                                            size = 20.dp,
                                            strokeWidth = 2.3.dp,
                                            fillOpacity = 0.14f,
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

private fun contrastingContentColor(background: Color): Color {
    val r = (background.red * 255f).roundToInt()
    val g = (background.green * 255f).roundToInt()
    val b = (background.blue * 255f).roundToInt()
    val yiq = (r * 299 + g * 587 + b * 114) / 1000f
    return if (yiq >= 128f) Color(0xFF111111) else Color.White
}

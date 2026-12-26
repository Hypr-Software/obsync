package com.hypr.obsync.ui.components

import android.animation.ValueAnimator
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.FastOutLinearInEasing
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.ripple
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathMeasure
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Fill
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.disabled
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlin.math.min

private enum class FoldSendStage {
    READY,
    FOLD,
    WAIT,
    FLY,
    DONE,
    ERROR,
}

private val FoldEase = CubicBezierEasing(0.22f, 1f, 0.36f, 1f)
private val DefaultFoldDarkBg = Color(0xFF242426)
private val DefaultFoldDarkFg = Color(0xFFFAFAFA)
private val DefaultFoldSuccess = Color(0xFF8CD8B6)
private val DefaultFoldError = Color(0xFFF29B91)

/**
 * Compose port of the FoldSend button: collapses the pill while folding the
 * paper plane, floats gently while waiting on the request, launches the plane
 * with speed trails on success, draws a checkmark, or spins into a retry icon
 * on failure.
 */
@Composable
fun FoldSendButton(
    onSend: suspend () -> Boolean,
    label: String,
    pendingLabel: String,
    successLabel: String,
    retryLabel: String,
    modifier: Modifier = Modifier,
    height: Dp = 60.dp,
    radius: Dp = 15.dp,
    background: Color = DefaultFoldDarkBg,
    contentColor: Color = DefaultFoldDarkFg,
    successColor: Color = DefaultFoldSuccess,
    errorColor: Color = DefaultFoldError,
    foldDurationMs: Int = 480,
    flightDurationMs: Int = 570,
    resetDelayMs: Long = 1_700L,
    disabled: Boolean = false,
    resetSignal: Int = 0,
    onSuccessFinished: () -> Unit = {},
    onError: () -> Unit = {},
    testTag: String = "feedback_submit_button",
) {
    val scope = rememberCoroutineScope()
    val currentOnSend by rememberUpdatedState(onSend)
    val currentOnSuccessFinished by rememberUpdatedState(onSuccessFinished)
    val currentOnError by rememberUpdatedState(onError)

    val reduceMotion = remember { !ValueAnimator.areAnimatorsEnabled() }
    val foldMs = if (reduceMotion) 0 else foldDurationMs.coerceAtLeast(0)
    val flightMs = if (reduceMotion) 0 else flightDurationMs.coerceAtLeast(0)
    val weightMs = if (reduceMotion) 0 else min(foldMs, 320)
    val collapseDelayMs = if (reduceMotion) 0 else (weightMs * 0.22f).toInt()

    var stage by remember { mutableStateOf(FoldSendStage.READY) }
    var isLocked by remember { mutableStateOf(false) }
    var runVersion by remember { mutableIntStateOf(0) }
    var activeJob by remember { mutableStateOf<Job?>(null) }

    val foldProgress = remember { Animatable(0f) }
    val flightProgress = remember { Animatable(0f) }
    val checkProgress = remember { Animatable(0f) }
    val statusEntry = remember { Animatable(1f) }

    LaunchedEffect(resetSignal) {
        if (resetSignal > 0 && stage == FoldSendStage.ERROR) {
            stage = FoldSendStage.READY
            isLocked = false
        }
    }

    DisposableEffect(Unit) {
        onDispose {
            runVersion++
            activeJob?.cancel()
        }
    }

    val isPending = stage == FoldSendStage.FOLD || stage == FoldSendStage.WAIT || stage == FoldSendStage.FLY
    val isDone = stage == FoldSendStage.DONE
    val isFailed = stage == FoldSendStage.ERROR
    val isFlying = stage == FoldSendStage.FLY

    val interactionSource = remember { MutableInteractionSource() }
    val isPressed by interactionSource.collectIsPressedAsState()
    val pressScale by animateFloatAsState(
        targetValue = if (isPressed && !disabled && !isPending && !isDone && !reduceMotion) 0.965f else 1f,
        animationSpec = spring(stiffness = 520f, dampingRatio = 0.62f),
        label = "fold_send_press_scale",
    )

    val waitTransition = rememberInfiniteTransition(label = "fold_send_wait")
    val waitPhase by waitTransition.animateFloat(
        initialValue = 0f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 1150, easing = FastOutSlowInEasing),
            repeatMode = RepeatMode.Restart,
        ),
        label = "fold_send_wait_phase",
    )

    fun triggerSend() {
        if (disabled || isLocked) return
        isLocked = true
        val token = ++runVersion
        fun isActive(): Boolean = token == runVersion

        activeJob?.cancel()
        activeJob = scope.launch {
            foldProgress.snapTo(0f)
            flightProgress.snapTo(0f)
            checkProgress.snapTo(0f)
            statusEntry.snapTo(0f)

            stage = FoldSendStage.FOLD
            var requestResult: Boolean? = null
            val requestJob = launch {
                requestResult = runCatching { currentOnSend() }.getOrDefault(false)
            }

            if (foldMs > 0) {
                foldProgress.animateTo(
                    targetValue = 1f,
                    animationSpec = tween(durationMillis = foldMs, easing = FastOutSlowInEasing),
                )
            } else {
                foldProgress.snapTo(1f)
            }

            if (!isActive()) return@launch

            if (requestResult == null) {
                stage = FoldSendStage.WAIT
                requestJob.join()
            }

            if (!isActive()) return@launch

            if (requestResult != true) {
                isLocked = false
                stage = FoldSendStage.ERROR
                if (weightMs > 0) {
                    statusEntry.animateTo(
                        targetValue = 1f,
                        animationSpec = tween(durationMillis = weightMs, easing = FoldEase),
                    )
                } else {
                    statusEntry.snapTo(1f)
                }
                currentOnError()
                return@launch
            }

            if (flightMs > 0) {
                stage = FoldSendStage.FLY
                flightProgress.animateTo(
                    targetValue = 1f,
                    animationSpec = tween(durationMillis = flightMs, easing = LinearEasing),
                )
            }

            if (!isActive()) return@launch

            stage = FoldSendStage.DONE
            launch {
                if (weightMs > 0) {
                    statusEntry.animateTo(1f, tween(durationMillis = weightMs, easing = FoldEase))
                } else {
                    statusEntry.snapTo(1f)
                }
            }
            if (weightMs > 0) {
                checkProgress.animateTo(1f, tween(durationMillis = weightMs, easing = FoldEase))
            } else {
                checkProgress.snapTo(1f)
            }

            delay(resetDelayMs.coerceAtLeast(0L))
            if (!isActive()) return@launch

            currentOnSuccessFinished()
            stage = FoldSendStage.READY
            foldProgress.snapTo(0f)
            flightProgress.snapTo(0f)
            isLocked = false
        }
    }

    val glyphDp = (height.value * 0.44f).dp
    val maxCorner = (height.value / 2f).dp
    val targetCorner = if (isPending) min(maxCorner.value, (radius + 4.dp).value).dp else min(maxCorner.value, radius.value).dp
    val animatedCorner by animateDpAsState(
        targetValue = targetCorner,
        animationSpec = tween(durationMillis = weightMs, delayMillis = if (isPending) collapseDelayMs else 0, easing = FoldEase),
        label = "fold_send_corner",
    )

    val labelText = when {
        isDone -> successLabel
        isFailed -> retryLabel
        isPending -> pendingLabel
        else -> label
    }

    val statusDesc = when {
        isPending -> pendingLabel
        isDone -> successLabel
        isFailed -> retryLabel
        else -> ""
    }

    BoxWithConstraints(
        modifier = modifier
            .fillMaxWidth()
            .height(height),
        contentAlignment = Alignment.Center,
    ) {
        val fullWidth = maxWidth
        val doneWidth = (height + 44.dp + (successLabel.length * height.value * 0.145f).dp).coerceAtMost(fullWidth)
        val targetWidth = when {
            isPending -> (height + 12.dp).coerceAtMost(fullWidth)
            isDone -> doneWidth
            else -> fullWidth
        }

        val animatedWidth by animateDpAsState(
            targetValue = targetWidth,
            animationSpec = tween(
                durationMillis = weightMs,
                delayMillis = if (isPending) collapseDelayMs else 0,
                easing = FoldEase,
            ),
            label = "fold_send_width",
        )

        val textAlpha by animateFloatAsState(
            targetValue = if (isPending) 0f else 1f,
            animationSpec = tween(
                durationMillis = if (isPending) (weightMs * 0.25f).toInt() else (weightMs * 0.6f).toInt(),
                delayMillis = if (isPending) 0 else (weightMs * 0.35f).toInt(),
                easing = FoldEase,
            ),
            label = "fold_send_text_alpha",
        )

        val planeShape = RoundedCornerShape(animatedCorner)
        val subtleBorder = if (isFailed) {
            errorColor.copy(alpha = 0.45f)
        } else if (isDone) {
            successColor.copy(alpha = 0.45f)
        } else {
            contentColor.copy(alpha = 0.10f)
        }

        Box(
            modifier = Modifier
                .width(animatedWidth)
                .height(height)
                .graphicsLayer {
                    scaleX = pressScale
                    scaleY = pressScale
                }
                .alpha(if (disabled) 0.48f else 1f)
                .clip(planeShape)
                .background(background, planeShape)
                .border(width = 1.dp, color = subtleBorder, shape = planeShape)
                .clickable(
                    interactionSource = interactionSource,
                    indication = ripple(color = contentColor.copy(alpha = 0.16f)),
                    enabled = !disabled && !isPending && !isDone,
                    role = Role.Button,
                    onClick = { triggerSend() },
                )
                .semantics {
                    contentDescription = if (isFailed) "$retryLabel. $label" else labelText
                    if (disabled || isPending || isDone) disabled()
                    if (statusDesc.isNotEmpty()) {
                        stateDescription = statusDesc
                        liveRegion = LiveRegionMode.Polite
                    }
                }
                .testTag(testTag),
            contentAlignment = Alignment.Center,
        ) {
            val fontSizeSp = (height.value * 0.275f).coerceIn(14f, 17f).sp

            Row(
                modifier = Modifier.fillMaxSize(),
                horizontalArrangement = Arrangement.Center,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Box(
                    modifier = Modifier.size(glyphDp),
                    contentAlignment = Alignment.Center,
                ) {
                    if (isDone || isFailed) {
                        val entry = statusEntry.value
                        val iconScale = 0.65f + 0.35f * entry
                        val iconRotation = if (isFailed) -120f * (1f - entry) else -10f * (1f - entry)
                        Canvas(
                            modifier = Modifier
                                .fillMaxSize()
                                .graphicsLayer {
                                    scaleX = iconScale
                                    scaleY = iconScale
                                    rotationZ = iconRotation
                                    alpha = entry
                                },
                        ) {
                            if (isFailed) {
                                drawRetryGlyph(errorColor)
                            } else {
                                drawCheckmarkGlyph(successColor, checkProgress.value)
                            }
                        }
                    } else {
                        val tFly = flightProgress.value
                        val waitBobY = if (stage == FoldSendStage.WAIT && !reduceMotion) {
                            val wave = kotlin.math.sin(waitPhase * Math.PI * 2.0).toFloat()
                            -wave * 2.5f
                        } else {
                            0f
                        }
                        val waitRot = if (stage == FoldSendStage.WAIT && !reduceMotion) {
                            val wave = kotlin.math.sin(waitPhase * Math.PI * 2.0).toFloat()
                            -wave * 4.5f
                        } else {
                            0f
                        }
                        val travelPx = (fullWidth.value * 0.72f).coerceAtMost(height.value * 2.35f)
                        val flyX = if (isFlying && !reduceMotion) sampleKeyframes(tFly, floatArrayOf(0f, 0.18f, 0.46f, 0.74f, 1f), floatArrayOf(0f, -6f, travelPx * 0.15f, travelPx * 0.57f, travelPx)) else 0f
                        val flyY = if (isFlying && !reduceMotion) sampleKeyframes(tFly, floatArrayOf(0f, 0.18f, 0.46f, 0.74f, 1f), floatArrayOf(0f, 2f, -height.value * 0.10f, -height.value * 0.76f, -height.value * 2.1f)) else waitBobY
                        val flyRot = if (isFlying && !reduceMotion) sampleKeyframes(tFly, floatArrayOf(0f, 0.18f, 0.46f, 0.74f, 1f), floatArrayOf(0f, 6f, -6f, -23f, -43f)) else waitRot
                        val flyScale = if (isFlying && !reduceMotion) sampleKeyframes(tFly, floatArrayOf(0f, 0.18f, 0.46f, 0.74f, 1f), floatArrayOf(1f, 0.94f, 1.1f, 0.94f, 0.55f)) else 1f
                        val flyAlpha = if (isFlying && !reduceMotion) sampleKeyframes(tFly, floatArrayOf(0f, 0.46f, 0.74f, 1f), floatArrayOf(1f, 1f, 0.92f, 0f)) else 1f

                        val foldT = when {
                            stage == FoldSendStage.FOLD -> foldProgress.value
                            isPending -> 1f
                            else -> 0f
                        }
                        val foldScale = if (stage == FoldSendStage.FOLD && !reduceMotion) {
                            sampleKeyframes(foldT, floatArrayOf(0f, 0.5f, 1f), floatArrayOf(1f, 0.86f, 1f))
                        } else {
                            1f
                        }
                        val foldRot = if (stage == FoldSendStage.FOLD && !reduceMotion) {
                            sampleKeyframes(foldT, floatArrayOf(0f, 0.5f, 1f), floatArrayOf(0f, -16f, 0f))
                        } else {
                            0f
                        }
                        val foldRotX = if (stage == FoldSendStage.FOLD && !reduceMotion) {
                            sampleKeyframes(foldT, floatArrayOf(0f, 0.35f, 0.72f, 1f), floatArrayOf(0f, 52f, -10f, 0f))
                        } else {
                            0f
                        }

                        if (isFlying && !reduceMotion) {
                            Canvas(modifier = Modifier.fillMaxSize()) {
                                drawFlightTrails(contentColor, tFly)
                            }
                        }

                        Canvas(
                            modifier = Modifier
                                .fillMaxSize()
                                .graphicsLayer {
                                    translationX = flyX.dp.toPx()
                                    translationY = flyY.dp.toPx()
                                    rotationZ = flyRot + foldRot
                                    rotationX = foldRotX
                                    scaleX = flyScale * foldScale
                                    scaleY = flyScale * foldScale
                                    alpha = flyAlpha
                                    cameraDistance = 10f * density
                                    transformOrigin = TransformOrigin.Center
                                },
                        ) {
                            drawMorphingPaperPlane(
                                color = contentColor,
                                foldT = foldT,
                                wingAlpha = if (isPending) 0.85f else 0f,
                            )
                        }
                    }
                }

                if (!isPending || textAlpha > 0.01f) {
                    Spacer(modifier = Modifier.width(if (isPending) 0.dp else 9.dp))
                    AnimatedContent(
                        targetState = if (isDone || isFailed) labelText else label,
                        transitionSpec = {
                            (
                                fadeIn(tween((weightMs * 0.8f).coerceAtLeast(120f).toInt(), easing = FoldEase)) +
                                    slideInVertically(tween((weightMs * 0.8f).coerceAtLeast(120f).toInt(), easing = FoldEase)) { 8 }
                                ) togetherWith
                                fadeOut(tween(110))
                        },
                        label = "fold_send_label",
                    ) { shownText ->
                        Text(
                            text = shownText,
                            style = MaterialTheme.typography.titleMedium.copy(
                                fontSize = fontSizeSp,
                                fontWeight = FontWeight.Medium,
                                letterSpacing = (-0.2).sp,
                            ),
                            color = contentColor,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.alpha(textAlpha),
                        )
                    }
                }
            }
        }
    }
}

private fun sampleKeyframes(t: Float, stops: FloatArray, values: FloatArray): Float {
    val clamped = t.coerceIn(0f, 1f)
    for (i in 0 until stops.lastIndex) {
        val a = stops[i]
        val b = stops[i + 1]
        if (clamped <= b) {
            val local = if (b > a) (clamped - a) / (b - a) else 1f
            val eased = FastOutSlowInEasing.transform(local)
            return values[i] + (values[i + 1] - values[i]) * eased
        }
    }
    return values.last()
}

private fun DrawScope.drawMorphingPaperPlane(
    color: Color,
    foldT: Float,
    wingAlpha: Float,
) {
    val s = size.minDimension / 32f
    val clamped = foldT.coerceIn(0f, 1f)

    // Layer 0: outer silhouette morphing from open paper plane to dart
    val p0 = Path().apply {
        val pts = interpolatePoints(
            t = clamped,
            start = floatArrayOf(4f, 12f, 4f, 10.4f, 26f, 3.8f, 28f, 6f, 21f, 28f, 19.3f, 28f, 14f, 18f, 13.2f, 17.2f),
            mid = floatArrayOf(4f, 11f, 4f, 10f, 28f, 9f, 28f, 11f, 9f, 23f, 8f, 22f, 12f, 16f, 11f, 14.5f),
            end = floatArrayOf(4f, 9f, 5f, 7.4f, 29f, 11f, 29f, 13f, 9f, 27f, 8f, 26f, 11f, 16f, 10.5f, 15f),
        )
        moveTo(pts[0] * s, pts[1] * s)
        lineTo(pts[2] * s, pts[3] * s)
        lineTo(pts[4] * s, pts[5] * s)
        lineTo(pts[6] * s, pts[7] * s)
        lineTo(pts[8] * s, pts[9] * s)
        lineTo(pts[10] * s, pts[11] * s)
        lineTo(pts[12] * s, pts[13] * s)
        lineTo(pts[14] * s, pts[15] * s)
        close()
    }
    drawPath(
        path = p0,
        color = color,
        style = Stroke(width = 2.15f * s, cap = StrokeCap.Round, join = StrokeJoin.Round),
    )

    // Layer 1: center crease line
    val crease = interpolatePoints(
        t = clamped,
        start = floatArrayOf(14f, 18f, 27.5f, 4.5f),
        mid = floatArrayOf(12f, 15f, 28f, 10f),
        end = floatArrayOf(11f, 15.5f, 29f, 12f),
    )
    drawLine(
        color = color,
        start = Offset(crease[0] * s, crease[1] * s),
        end = Offset(crease[2] * s, crease[3] * s),
        strokeWidth = 2.15f * s,
        cap = StrokeCap.Round,
    )

    // Layer 2: shaded underside keel fold emerging as the dart closes
    if (wingAlpha > 0.01f) {
        val keel = interpolatePoints(
            t = clamped,
            start = floatArrayOf(14f, 18f, 14f, 18f, 14f, 18f),
            mid = floatArrayOf(12f, 15f, 9f, 22f, 15f, 18f),
            end = floatArrayOf(11f, 15.5f, 16f, 22f, 17f, 14.5f),
        )
        val p2 = Path().apply {
            moveTo(keel[0] * s, keel[1] * s)
            lineTo(keel[2] * s, keel[3] * s)
            lineTo(keel[4] * s, keel[5] * s)
        }
        drawPath(
            path = p2,
            color = color.copy(alpha = 0.29f * wingAlpha),
            style = Fill,
        )
        drawPath(
            path = p2,
            color = color.copy(alpha = wingAlpha),
            style = Stroke(width = 1.45f * s, cap = StrokeCap.Round, join = StrokeJoin.Round),
        )
    }
}

private fun interpolatePoints(
    t: Float,
    start: FloatArray,
    mid: FloatArray,
    end: FloatArray,
): FloatArray {
    val out = FloatArray(start.size)
    if (t <= 0.5f) {
        val local = (t * 2f).coerceIn(0f, 1f)
        for (i in start.indices) out[i] = start[i] + (mid[i] - start[i]) * local
    } else {
        val local = ((t - 0.5f) * 2f).coerceIn(0f, 1f)
        for (i in start.indices) out[i] = mid[i] + (end[i] - mid[i]) * local
    }
    return out
}

private fun DrawScope.drawFlightTrails(color: Color, t: Float) {
    val s = size.minDimension / 32f
    val alpha = sampleKeyframes(t, floatArrayOf(0f, 0.4f, 0.7f, 1f), floatArrayOf(0f, 0.5f, 0.36f, 0f))
    if (alpha <= 0.01f) return
    val segLen = sampleKeyframes(t, floatArrayOf(0f, 0.4f, 0.7f, 1f), floatArrayOf(0f, 0.16f, 0.28f, 0f))
    val offset = sampleKeyframes(t, floatArrayOf(0f, 0.4f, 0.7f, 1f), floatArrayOf(0f, 0f, 0.24f, 0.98f))
    val eased = FastOutLinearInEasing.transform(offset)

    val trails = listOf(
        Path().apply {
            moveTo(-6f * s, 17f * s)
            quadraticTo(55f * s, 14f * s, 148f * s, -114f * s)
        } to 2f * s,
        Path().apply {
            moveTo(2f * s, 23f * s)
            quadraticTo(45f * s, 22f * s, 103f * s, -42f * s)
        } to 1.5f * s,
    )

    val measure = PathMeasure()
    trails.forEach { (path, strokeW) ->
        measure.setPath(path, false)
        val total = measure.length
        val startD = (eased * total).coerceIn(0f, total)
        val stopD = ((eased + segLen) * total).coerceIn(startD, total)
        if (stopD > startD) {
            val slice = Path()
            measure.getSegment(startD, stopD, slice, true)
            drawPath(
                path = slice,
                color = color.copy(alpha = alpha),
                style = Stroke(width = strokeW, cap = StrokeCap.Round),
            )
        }
    }
}

private fun DrawScope.drawCheckmarkGlyph(color: Color, progress: Float) {
    val s = size.minDimension / 32f
    val path = Path().apply {
        moveTo(5.5f * s, 16f * s)
        lineTo(12.5f * s, 23f * s)
        lineTo(26.5f * s, 9f * s)
    }
    val measure = PathMeasure().apply { setPath(path, false) }
    val drawn = Path()
    measure.getSegment(0f, measure.length * progress.coerceIn(0f, 1f), drawn, true)
    drawPath(
        path = drawn,
        color = color,
        style = Stroke(width = 2.6f * s, cap = StrokeCap.Round, join = StrokeJoin.Round),
    )
}

private fun DrawScope.drawRetryGlyph(color: Color) {
    val s = size.minDimension / 32f
    val arcPath = Path().apply {
        arcTo(
            rect = androidx.compose.ui.geometry.Rect(
                left = 4f * s,
                top = 4f * s,
                right = 28f * s,
                bottom = 28f * s,
            ),
            startAngleDegrees = 205f,
            sweepAngleDegrees = 310f,
            forceMoveTo = true,
        )
    }
    drawPath(
        path = arcPath,
        color = color,
        style = Stroke(width = 2.6f * s, cap = StrokeCap.Round, join = StrokeJoin.Round),
    )
    val arrow = Path().apply {
        moveTo(5f * s, 4f * s)
        lineTo(5f * s, 12f * s)
        lineTo(13f * s, 12f * s)
    }
    drawPath(
        path = arrow,
        color = color,
        style = Stroke(width = 2.6f * s, cap = StrokeCap.Round, join = StrokeJoin.Round),
    )
}

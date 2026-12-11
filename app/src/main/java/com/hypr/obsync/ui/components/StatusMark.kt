package com.hypr.obsync.ui.components

import android.animation.ValueAnimator
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathMeasure
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlin.math.PI
import kotlin.math.max
import kotlin.math.roundToInt

enum class StatusMarkStatus {
    PENDING,
    RUNNING,
    DONE,
    FAILED,
    CANCELLED,
}

private const val IDLE_DASH_RATIO = 0.30f
private val MorphEase = CubicBezierEasing(0.77f, 0f, 0.175f, 1f)
private val DrawEase = CubicBezierEasing(0.23f, 1f, 0.32f, 1f)

/**
 * Native Compose port of the StatusMark progress indicator:
 * - PENDING / CANCELLED: subtle dashed ring
 * - RUNNING (indeterminate): morphs into a solid spinning arc
 * - RUNNING (determinate): morphs into a smooth radial progress ring
 * - DONE / FAILED: settles with a soft scale pop and draws check / cross
 */
@Composable
fun StatusMark(
    status: StatusMarkStatus,
    modifier: Modifier = Modifier,
    progress: Float? = null,
    label: String? = null,
    color: Color = LocalContentColor.current,
    doneColor: Color = Color(0xFF22C55E),
    errorColor: Color = Color(0xFFEF4444),
    size: Dp = 20.dp,
    strokeWidth: Dp = 2.dp,
    dashes: Int = 8,
    spinDurationMs: Int = 1_100,
    arcLength: Float = 0.68f,
    drawDurationMs: Int = 240,
    fillOpacity: Float = 0.06f,
    strike: Boolean = false,
    strikeDelayMs: Int = 60,
    textStyle: TextStyle = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.SemiBold),
) {
    val reduceMotion = remember { !ValueAnimator.areAnimatorsEnabled() }
    val determinate = status == StatusMarkStatus.RUNNING && progress != null && progress.isFinite()
    val indeterminate = status == StatusMarkStatus.RUNNING && !determinate
    val solid = status == StatusMarkStatus.RUNNING || status == StatusMarkStatus.DONE || status == StatusMarkStatus.FAILED
    val targetArc = when {
        indeterminate -> arcLength.coerceIn(0f, 1f)
        determinate -> progress!!.coerceIn(0f, 1f)
        else -> 1f
    }

    val ringColor by animateColorAsState(
        targetValue = when (status) {
            StatusMarkStatus.DONE -> doneColor
            StatusMarkStatus.FAILED -> errorColor
            else -> color
        },
        animationSpec = tween(durationMillis = if (reduceMotion) 0 else 200),
        label = "status_mark_color",
    )
    val trackAlpha by animateFloatAsState(
        targetValue = if (status == StatusMarkStatus.RUNNING) 0.22f else 0f,
        animationSpec = tween(durationMillis = if (reduceMotion) 0 else 200),
        label = "status_mark_track_alpha",
    )
    val innerFillAlpha by animateFloatAsState(
        targetValue = if (status == StatusMarkStatus.DONE || status == StatusMarkStatus.FAILED) fillOpacity else 0f,
        animationSpec = tween(durationMillis = if (reduceMotion) 0 else 180),
        label = "status_mark_fill_alpha",
    )
    val ringAlpha by animateFloatAsState(
        targetValue = if (solid) 1f else 0.55f,
        animationSpec = tween(durationMillis = if (reduceMotion) 0 else 200),
        label = "status_mark_ring_alpha",
    )
    val labelAlpha by animateFloatAsState(
        targetValue = when (status) {
            StatusMarkStatus.RUNNING, StatusMarkStatus.FAILED -> 1f
            StatusMarkStatus.PENDING -> 0.75f
            StatusMarkStatus.DONE -> if (strike) 0.70f else 1f
            StatusMarkStatus.CANCELLED -> 0.55f
        },
        animationSpec = tween(durationMillis = if (reduceMotion) 0 else 200),
        label = "status_mark_label_alpha",
    )

    val modeAnim = remember { Animatable(if (solid) 1f else 0f) }
    val arcAnim = remember { Animatable(targetArc) }
    val checkAnim = remember { Animatable(if (status == StatusMarkStatus.DONE) 1f else 0f) }
    val crossAnim = remember {
        Animatable(if (status == StatusMarkStatus.FAILED || status == StatusMarkStatus.CANCELLED) 1f else 0f)
    }
    val settleScale = remember { Animatable(1f) }
    val strikeAnim = remember { Animatable(if (status == StatusMarkStatus.DONE && strike) 1f else 0f) }

    val spinTransition = rememberInfiniteTransition(label = "status_mark_spin")
    val spinAngle by spinTransition.animateFloat(
        initialValue = 0f,
        targetValue = 360f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = spinDurationMs.coerceAtLeast(300), easing = LinearEasing),
            repeatMode = RepeatMode.Restart,
        ),
        label = "status_mark_spin_angle",
    )

    LaunchedEffect(status, solid, targetArc, reduceMotion) {
        if (reduceMotion) {
            modeAnim.snapTo(if (solid) 1f else 0f)
            arcAnim.snapTo(targetArc)
            checkAnim.snapTo(if (status == StatusMarkStatus.DONE) 1f else 0f)
            crossAnim.snapTo(if (status == StatusMarkStatus.FAILED || status == StatusMarkStatus.CANCELLED) 1f else 0f)
            settleScale.snapTo(1f)
            strikeAnim.snapTo(if (status == StatusMarkStatus.DONE && strike) 1f else 0f)
            return@LaunchedEffect
        }

        if (modeAnim.value == 0f) {
            arcAnim.snapTo(targetArc)
        }
        launch {
            modeAnim.animateTo(
                targetValue = if (solid) 1f else 0f,
                animationSpec = tween(durationMillis = 300, easing = MorphEase),
            )
        }
        launch {
            arcAnim.animateTo(
                targetValue = targetArc,
                animationSpec = spring(dampingRatio = Spring.DampingRatioNoBouncy, stiffness = 438f),
            )
        }

        when (status) {
            StatusMarkStatus.DONE -> {
                crossAnim.snapTo(0f)
                launch {
                    settleScale.snapTo(1f)
                    settleScale.animateTo(0.88f, tween(88, easing = DrawEase))
                    settleScale.animateTo(1.075f, tween(122, easing = DrawEase))
                    settleScale.animateTo(1f, tween(140, easing = DrawEase))
                }
                launch {
                    delay(120L)
                    checkAnim.animateTo(1f, tween(drawDurationMs, easing = DrawEase))
                }
                if (strike) {
                    launch {
                        delay(120L + strikeDelayMs.toLong())
                        strikeAnim.animateTo(1f, tween(280, easing = DrawEase))
                    }
                } else {
                    strikeAnim.snapTo(0f)
                }
            }

            StatusMarkStatus.FAILED, StatusMarkStatus.CANCELLED -> {
                checkAnim.snapTo(0f)
                strikeAnim.snapTo(0f)
                if (status == StatusMarkStatus.FAILED) {
                    launch {
                        settleScale.snapTo(1f)
                        settleScale.animateTo(0.88f, tween(88, easing = DrawEase))
                        settleScale.animateTo(1.075f, tween(122, easing = DrawEase))
                        settleScale.animateTo(1f, tween(140, easing = DrawEase))
                    }
                }
                launch {
                    delay(120L)
                    crossAnim.animateTo(1f, tween(drawDurationMs, easing = DrawEase))
                }
            }

            StatusMarkStatus.PENDING, StatusMarkStatus.RUNNING -> {
                checkAnim.snapTo(0f)
                crossAnim.snapTo(0f)
                strikeAnim.snapTo(0f)
                settleScale.snapTo(1f)
            }
        }
    }

    val spokenState = buildString {
        if (label != null) append(label)
        if (determinate) {
            val pct = (progress!!.coerceIn(0f, 1f) * 100f).roundToInt()
            if (isNotEmpty()) append(", ")
            append("$pct%")
        }
    }

    val density = LocalDensity.current
    val strokePx = with(density) { strokeWidth.toPx() }
    val gapDp = (size.value * 0.42f).dp

    Row(
        modifier = modifier.semantics {
            if (spokenState.isNotEmpty()) contentDescription = spokenState
            if (status == StatusMarkStatus.RUNNING) liveRegion = LiveRegionMode.Polite
        },
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(gapDp),
    ) {
        Canvas(
            modifier = Modifier
                .size(size)
                .graphicsLayer {
                    scaleX = settleScale.value
                    scaleY = settleScale.value
                    transformOrigin = TransformOrigin.Center
                },
        ) {
            val dim = this.size.minDimension
            val scale = dim / 24f
            val r = (10f - (strokeWidth.value / 2f)).coerceAtLeast(1f) * scale
            val stroke = strokePx.coerceAtLeast(1.5f)
            val center = Offset(dim / 2f, dim / 2f)
            val topLeft = Offset(center.x - r, center.y - r)
            val arcSize = Size(r * 2f, r * 2f)

            // Soft fill tint on done/failed
            if (innerFillAlpha > 0.001f) {
                drawCircle(
                    color = ringColor.copy(alpha = innerFillAlpha),
                    radius = r,
                    center = center,
                )
            }

            // Subtle circular track during running
            if (trackAlpha > 0.001f) {
                drawCircle(
                    color = ringColor.copy(alpha = trackAlpha),
                    radius = r,
                    center = center,
                    style = Stroke(width = stroke),
                )
            }

            // Primary ring morphing between dashed idle ring and solid/progress arc
            val m = modeAnim.value
            val a = arcAnim.value.coerceIn(0f, 1f)
            val count = max(1, dashes)
            val dashPeriodDeg = 360f / count
            val rotationOffset = if (indeterminate && !reduceMotion) spinAngle else 0f

            rotate(degrees = -90f + rotationOffset, pivot = center) {
                if (m < 0.99f) {
                    val dashedSweep = IDLE_DASH_RATIO * dashPeriodDeg * (1f - m)
                    if (dashedSweep > 0.5f) {
                        for (i in 0 until count) {
                            drawArc(
                                color = ringColor.copy(alpha = ringAlpha * (1f - m)),
                                startAngle = i * dashPeriodDeg,
                                sweepAngle = dashedSweep,
                                useCenter = false,
                                topLeft = topLeft,
                                size = arcSize,
                                style = Stroke(width = stroke, cap = StrokeCap.Round),
                            )
                        }
                    }
                }
                if (m > 0.01f) {
                    val circumference = (2.0 * PI * r).toFloat()
                    val dashLen = IDLE_DASH_RATIO * (circumference / count)
                    val blendedArc = (dashLen / circumference) + (a - (dashLen / circumference)) * m
                    val sweepDeg = (blendedArc * 360f).coerceIn(0f, 360f)
                    if (sweepDeg > 0.5f) {
                        drawArc(
                            color = ringColor.copy(alpha = ringAlpha * m),
                            startAngle = 0f,
                            sweepAngle = sweepDeg,
                            useCenter = false,
                            topLeft = topLeft,
                            size = arcSize,
                            style = Stroke(width = stroke, cap = StrokeCap.Round),
                        )
                    }
                }
            }

            // Animated checkmark draw-on: M7.5 12.25 10.5 15.25 16.75 8.75
            if (checkAnim.value > 0.01f) {
                val checkPath = Path().apply {
                    moveTo(7.5f * scale, 12.25f * scale)
                    lineTo(10.5f * scale, 15.25f * scale)
                    lineTo(16.75f * scale, 8.75f * scale)
                }
                val measure = PathMeasure().apply { setPath(checkPath, false) }
                val drawn = Path()
                measure.getSegment(0f, measure.length * checkAnim.value.coerceIn(0f, 1f), drawn, true)
                drawPath(
                    path = drawn,
                    color = ringColor,
                    style = Stroke(width = stroke, cap = StrokeCap.Round, join = StrokeJoin.Round),
                )
            }

            // Animated cross draw-on: M8.5 8.5 15.5 15.5 / M15.5 8.5 8.5 15.5
            if (crossAnim.value > 0.01f) {
                val p = crossAnim.value.coerceIn(0f, 1f)
                val seg1 = Path().apply {
                    moveTo(8.5f * scale, 8.5f * scale)
                    lineTo(15.5f * scale, 15.5f * scale)
                }
                val seg2 = Path().apply {
                    moveTo(15.5f * scale, 8.5f * scale)
                    lineTo(8.5f * scale, 15.5f * scale)
                }
                val m1 = PathMeasure().apply { setPath(seg1, false) }
                val d1 = Path()
                m1.getSegment(0f, m1.length * p, d1, true)
                drawPath(
                    path = d1,
                    color = ringColor,
                    style = Stroke(width = stroke, cap = StrokeCap.Round, join = StrokeJoin.Round),
                )
                val m2 = PathMeasure().apply { setPath(seg2, false) }
                val d2 = Path()
                m2.getSegment(0f, m2.length * p, d2, true)
                drawPath(
                    path = d2,
                    color = ringColor,
                    style = Stroke(width = stroke, cap = StrokeCap.Round, join = StrokeJoin.Round),
                )
            }
        }

        if (label != null) {
            Box(
                modifier = Modifier
                    .alpha(labelAlpha)
                    .drawWithContent {
                        drawContent()
                        if (strike && strikeAnim.value > 0.01f) {
                            val strokeH = max(1.dp.toPx(), this.size.height * 0.06f)
                            val y = this.size.height / 2f
                            drawLine(
                                color = color.copy(alpha = 0.85f),
                                start = Offset(0f, y),
                                end = Offset(this.size.width * strikeAnim.value, y),
                                strokeWidth = strokeH,
                                cap = StrokeCap.Round,
                            )
                        }
                    },
            ) {
                Text(
                    text = label,
                    style = textStyle,
                    color = color,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}

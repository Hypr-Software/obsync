package com.hypr.obsync.ui.components

import androidx.activity.compose.BackHandler
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.draggable
import androidx.compose.foundation.gestures.rememberDraggableState
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Outline
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.layout.layout
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.Velocity
import androidx.compose.ui.unit.dp
import com.hypr.obsync.R
import com.hypr.obsync.feedback.FeedbackCue
import com.hypr.obsync.feedback.LocalTapticSoundEngine
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.launch
import kotlin.math.roundToInt

/**
 * Reusable overlay drawer whose collapsed height automatically matches its first card.
 * Overlays the underlying UI without resizing it, and smoothly transitions top corners
 * from 28.dp down to 0.dp in the graphics layer when dragged to the top of the screen.
 */
@Composable
fun OverlayCardDrawer(
    cards: List<@Composable () -> Unit>,
    modifier: Modifier = Modifier,
) {
    if (cards.isEmpty()) return

    val density = LocalDensity.current
    val scope = rememberCoroutineScope()
    val scrollState = rememberScrollState()

    val statusTopDp = WindowInsets.statusBars.asPaddingValues().calculateTopPadding()
    val navBottomDp = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()
    val statusTopPx = with(density) { statusTopDp.toPx() }
    val navBottomPx = with(density) { navBottomDp.toPx() }
    val fallbackHandlePx = with(density) { 32.dp.toPx() }
    val bottomPeekGapPx = with(density) { 16.dp.toPx() }
    val fallbackCardPx = with(density) { 148.dp.toPx() }
    val transitionZonePx = statusTopPx + with(density) { 56.dp.toPx() }

    var handleHeightPx by remember { mutableIntStateOf(0) }
    var firstCardHeightPx by remember { mutableIntStateOf(0) }
    var isExpanded by rememberSaveable { mutableStateOf(false) }
    val feedback = LocalTapticSoundEngine.current

    BoxWithConstraints(
        modifier = modifier.fillMaxSize(),
        contentAlignment = Alignment.TopCenter,
    ) {
        val totalHeightPx = with(density) { maxHeight.toPx() }
        val measuredHandlePx = if (handleHeightPx > 0) handleHeightPx.toFloat() else fallbackHandlePx
        val measuredFirstPx = if (firstCardHeightPx > 0) firstCardHeightPx.toFloat() else fallbackCardPx
        val desiredPeekPx = measuredHandlePx + measuredFirstPx + bottomPeekGapPx + navBottomPx
        val clampedPeekPx = desiredPeekPx.coerceIn(
            minimumValue = with(density) { 96.dp.toPx() },
            maximumValue = totalHeightPx * 0.68f,
        )
        val collapsedOffsetY = (totalHeightPx - clampedPeekPx).coerceAtLeast(0f)
        val expandedOffsetY = 0f

        val offsetY = remember { Animatable(if (isExpanded) expandedOffsetY else collapsedOffsetY) }
        val latestCollapsedY = rememberUpdatedState(collapsedOffsetY)

        LaunchedEffect(collapsedOffsetY) {
            offsetY.updateBounds(lowerBound = expandedOffsetY, upperBound = collapsedOffsetY)
            if (!isExpanded) {
                if (firstCardHeightPx == 0) {
                    offsetY.snapTo(collapsedOffsetY)
                } else {
                    offsetY.animateTo(
                        targetValue = collapsedOffsetY,
                        animationSpec = spring(
                            dampingRatio = Spring.DampingRatioNoBouncy,
                            stiffness = Spring.StiffnessMediumLow,
                        ),
                    )
                }
            }
        }

        val settleDrawer: (Float) -> Unit = { velocityY ->
            val targetCollapsed = latestCollapsedY.value
            val current = offsetY.value
            val midpoint = targetCollapsed * 0.55f
            val shouldExpand = when {
                velocityY < -550f -> true
                velocityY > 550f -> false
                else -> current < midpoint
            }
            val wasExpanded = isExpanded
            isExpanded = shouldExpand
            if (shouldExpand != wasExpanded) {
                feedback?.play(FeedbackCue.ROCKER)
            }
            val target = if (shouldExpand) expandedOffsetY else targetCollapsed
            scope.launch {
                if (!shouldExpand) {
                    scrollState.scrollTo(0)
                }
                offsetY.animateTo(
                    targetValue = target,
                    initialVelocity = velocityY,
                    animationSpec = spring(
                        dampingRatio = 0.88f,
                        stiffness = Spring.StiffnessMediumLow,
                    ),
                )
            }
        }

        BackHandler(enabled = isExpanded) {
            feedback?.play(FeedbackCue.UNDO)
            isExpanded = false
            scope.launch {
                scrollState.scrollTo(0)
                offsetY.animateTo(
                    targetValue = latestCollapsedY.value,
                    animationSpec = spring(
                        dampingRatio = 0.88f,
                        stiffness = Spring.StiffnessMediumLow,
                    ),
                )
            }
        }

        val nestedScrollConnection = remember {
            object : NestedScrollConnection {
                override fun onPreScroll(available: Offset, source: NestedScrollSource): Offset {
                    val dy = available.y
                    val upper = latestCollapsedY.value
                    if (dy < 0f && offsetY.value > expandedOffsetY) {
                        val next = (offsetY.value + dy).coerceIn(expandedOffsetY, upper)
                        val consumed = next - offsetY.value
                        scope.launch(start = CoroutineStart.UNDISPATCHED) { offsetY.snapTo(next) }
                        return Offset(0f, consumed)
                    }
                    return Offset.Zero
                }

                override fun onPostScroll(
                    consumed: Offset,
                    available: Offset,
                    source: NestedScrollSource,
                ): Offset {
                    val dy = available.y
                    val upper = latestCollapsedY.value
                    if (dy > 0f && scrollState.value == 0) {
                        val next = (offsetY.value + dy).coerceIn(expandedOffsetY, upper)
                        val used = next - offsetY.value
                        scope.launch(start = CoroutineStart.UNDISPATCHED) { offsetY.snapTo(next) }
                        return Offset(0f, used)
                    }
                    return Offset.Zero
                }

                override suspend fun onPostFling(consumed: Velocity, available: Velocity): Velocity {
                    val upper = latestCollapsedY.value
                    if (offsetY.value > expandedOffsetY && offsetY.value < upper) {
                        settleDrawer(available.y)
                    }
                    return super.onPostFling(consumed, available)
                }
            }
        }

        val drawerOutlineShape = remember(transitionZonePx) {
            object : Shape {
                override fun createOutline(
                    size: Size,
                    layoutDirection: LayoutDirection,
                    density: Density,
                ): Outline {
                    val cur = offsetY.value.coerceIn(expandedOffsetY, latestCollapsedY.value)
                    val fraction = (cur / maxOf(1f, transitionZonePx)).coerceIn(0f, 1f)
                    val cornerPx = with(density) { (28.dp * fraction).toPx() }
                    return if (cornerPx <= 0.5f) {
                        Outline.Rectangle(Rect(0f, 0f, size.width, size.height))
                    } else {
                        Outline.Rounded(
                            RoundRect(
                                left = 0f,
                                top = 0f,
                                right = size.width,
                                bottom = size.height,
                                topLeftCornerRadius = CornerRadius(cornerPx, cornerPx),
                                topRightCornerRadius = CornerRadius(cornerPx, cornerPx),
                            ),
                        )
                    }
                }
            }
        }

        val borderColor = MaterialTheme.colorScheme.outlineVariant
        val drawerToggleDesc = stringResource(if (isExpanded) R.string.drawer_collapse_icon else R.string.drawer_expand_icon)

        val draggableState = rememberDraggableState { delta ->
            val next = (offsetY.value + delta).coerceIn(expandedOffsetY, latestCollapsedY.value)
            scope.launch(start = CoroutineStart.UNDISPATCHED) { offsetY.snapTo(next) }
        }

        Surface(
            modifier = Modifier
                .widthIn(max = 640.dp)
                .fillMaxSize()
                .offset {
                    IntOffset(
                        0,
                        offsetY.value.coerceIn(expandedOffsetY, latestCollapsedY.value).roundToInt(),
                    )
                }
                .graphicsLayer {
                    shape = drawerOutlineShape
                    clip = true
                }
                .drawWithContent {
                    drawContent()
                    val cur = offsetY.value.coerceIn(expandedOffsetY, latestCollapsedY.value)
                    val fraction = (cur / maxOf(1f, transitionZonePx)).coerceIn(0f, 1f)
                    val borderAlpha = 0.7f * fraction
                    if (borderAlpha > 0.04f) {
                        val cornerPx = 28.dp.toPx() * fraction
                        drawRoundRect(
                            color = borderColor.copy(alpha = borderAlpha),
                            topLeft = Offset(0.5.dp.toPx(), 0.5.dp.toPx()),
                            size = Size(size.width - 1.dp.toPx(), size.height + cornerPx),
                            cornerRadius = CornerRadius(cornerPx, cornerPx),
                            style = Stroke(width = 1.dp.toPx()),
                        )
                    }
                }
                .nestedScroll(nestedScrollConnection)
                .draggable(
                    state = draggableState,
                    orientation = Orientation.Vertical,
                    onDragStopped = { velocity -> settleDrawer(velocity) },
                )
                .testTag("overlay_card_drawer"),
            shape = RoundedCornerShape(0.dp),
            color = MaterialTheme.colorScheme.surfaceContainerLow,
        ) {
            Column(
                modifier = Modifier.fillMaxSize(),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                // Status bar inset that vanishes immediately as soon as the drawer leaves the top edge
                Spacer(
                    modifier = Modifier
                        .fillMaxWidth()
                        .layout { measurable, constraints ->
                            val cur = offsetY.value.coerceIn(expandedOffsetY, latestCollapsedY.value)
                            val insetPx = (statusTopPx - cur).coerceIn(0f, statusTopPx).roundToInt()
                            val placeable = measurable.measure(
                                constraints.copy(minHeight = insetPx, maxHeight = insetPx),
                            )
                            layout(placeable.width, insetPx) {
                                placeable.placeRelative(0, 0)
                            }
                        },
                )

                // Drag handle with generous breathing room
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .onSizeChanged { size ->
                            if (size.height > 0 && size.height != handleHeightPx) {
                                handleHeightPx = size.height
                            }
                        }
                        .padding(top = 14.dp, bottom = 14.dp)
                        .clickable(
                            interactionSource = remember { MutableInteractionSource() },
                            indication = null,
                        ) {
                            feedback?.play(FeedbackCue.ROCKER)
                            val targetExpanded = !isExpanded
                            isExpanded = targetExpanded
                            scope.launch {
                                if (!targetExpanded) scrollState.scrollTo(0)
                                offsetY.animateTo(
                                    targetValue = if (targetExpanded) expandedOffsetY else latestCollapsedY.value,
                                    animationSpec = spring(
                                        dampingRatio = 0.88f,
                                        stiffness = Spring.StiffnessMediumLow,
                                    ),
                                )
                            }
                        }
                        .semantics {
                            contentDescription = drawerToggleDesc
                        }
                        .testTag("drawer_drag_handle"),
                    contentAlignment = Alignment.Center,
                ) {
                    Box(
                        modifier = Modifier
                            .width(42.dp)
                            .height(4.dp)
                            .clip(CircleShape)
                            .background(MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.45f)),
                    )
                }

                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .weight(1f)
                        .verticalScroll(scrollState, enabled = isExpanded)
                        .padding(horizontal = 16.dp)
                        .padding(bottom = navBottomDp + 16.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    cards.forEachIndexed { index, cardContent ->
                        Box(
                            modifier = if (index == 0) {
                                Modifier
                                    .fillMaxWidth()
                                    .onSizeChanged { size ->
                                        if (size.height > 0 && size.height != firstCardHeightPx) {
                                            firstCardHeightPx = size.height
                                        }
                                    }
                            } else {
                                Modifier.fillMaxWidth()
                            },
                        ) {
                            cardContent()
                        }
                    }
                    Spacer(modifier = Modifier.height(8.dp))
                }
            }
        }
    }
}

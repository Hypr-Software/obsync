package com.hypr.obsync.ui.components

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.ErrorOutline
import androidx.compose.material.icons.rounded.WarningAmber
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.hypr.obsync.R
import com.hypr.obsync.data.local.SyncOutcome
import com.hypr.obsync.data.local.VaultSyncStatus
import com.hypr.obsync.sync.PillToastEvent
import com.hypr.obsync.sync.PillToastTone
import com.hypr.obsync.ui.theme.ObsidianPurple
import com.hypr.obsync.ui.theme.ObsyncTheme

@Composable
fun MonochromeCard(
    modifier: Modifier = Modifier,
    contentPadding: PaddingValues = PaddingValues(20.dp),
    onClick: (() -> Unit)? = null,
    content: @Composable ColumnScope.() -> Unit,
) {
    val cardModifier = if (onClick != null) {
        modifier
            .fillMaxWidth()
            .clip(MaterialTheme.shapes.large)
            .clickable(onClick = onClick)
    } else {
        modifier.fillMaxWidth()
    }

    Surface(
        modifier = cardModifier,
        shape = MaterialTheme.shapes.large,
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
    ) {
        Column(
            modifier = Modifier.padding(contentPadding),
            content = content,
        )
    }
}

@Composable
fun SemanticStatePill(
    label: String,
    tone: PillToastTone,
    modifier: Modifier = Modifier,
) {
    val semantic = ObsyncTheme.semantic
    val (bg, fg, dot) = when (tone) {
        PillToastTone.SUCCESS -> Triple(
            semantic.successContainer,
            semantic.success,
            semantic.success,
        )

        PillToastTone.WARNING -> Triple(
            semantic.warningContainer,
            semantic.warning,
            semantic.warning,
        )

        PillToastTone.ERROR -> Triple(
            semantic.errorContainer,
            semantic.error,
            semantic.error,
        )

        PillToastTone.SYNCING, PillToastTone.NEUTRAL, PillToastTone.OFFLINE -> Triple(
            MaterialTheme.colorScheme.surfaceContainerHigh,
            MaterialTheme.colorScheme.onSurface,
            MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }

    Row(
        modifier = modifier
            .clip(CircleShape)
            .background(bg)
            .padding(horizontal = 12.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Box(
            modifier = Modifier
                .size(7.dp)
                .clip(CircleShape)
                .background(dot),
        )
        Text(
            text = label,
            style = MaterialTheme.typography.labelMedium,
            color = fg,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

fun VaultSyncStatus.toTone(): PillToastTone = when (this) {
    VaultSyncStatus.SYNCED, VaultSyncStatus.UP_TO_DATE -> PillToastTone.SUCCESS
    VaultSyncStatus.SYNCING, VaultSyncStatus.CLONING, VaultSyncStatus.CONFLICT_RESOLVED -> PillToastTone.WARNING
    VaultSyncStatus.ERROR -> PillToastTone.ERROR
    VaultSyncStatus.IDLE -> PillToastTone.NEUTRAL
}

fun SyncOutcome.toTone(): PillToastTone = when (this) {
    SyncOutcome.CLONED, SyncOutcome.PULLED, SyncOutcome.PUSHED, SyncOutcome.ALREADY_UP_TO_DATE -> PillToastTone.SUCCESS
    SyncOutcome.CONFLICT_RESOLVED -> PillToastTone.WARNING
    SyncOutcome.FAILED -> PillToastTone.ERROR
}

@Composable
fun BottomPillToastOverlay(
    event: PillToastEvent?,
    modifier: Modifier = Modifier,
) {
    var displayedEvent by remember { mutableStateOf<PillToastEvent?>(null) }
    if (event != null) {
        displayedEvent = event
    }

    val morphEasing = remember { CubicBezierEasing(0.22f, 1f, 0.36f, 1f) }
    val exitEasing = remember { CubicBezierEasing(0.4f, 0f, 1f, 1f) }

    AnimatedVisibility(
        visible = event != null,
        modifier = modifier,
        enter = slideInVertically(
            animationSpec = tween(durationMillis = 280, easing = morphEasing),
            initialOffsetY = { -it / 2 },
        ) + fadeIn(animationSpec = tween(durationMillis = 220)) +
            scaleIn(initialScale = 0.92f, animationSpec = tween(durationMillis = 280, easing = morphEasing)),
        exit = slideOutVertically(
            animationSpec = tween(durationMillis = 220, easing = exitEasing),
            targetOffsetY = { -it / 2 },
        ) + fadeOut(animationSpec = tween(durationMillis = 180)) +
            scaleOut(targetScale = 0.94f, animationSpec = tween(durationMillis = 220, easing = exitEasing)),
    ) {
        displayedEvent?.let { toast ->
            val hasText = toast.message.isNotBlank()
            val semantic = ObsyncTheme.semantic
            val borderColor by animateColorAsState(
                targetValue = when (toast.tone) {
                    PillToastTone.SUCCESS -> semantic.success.copy(alpha = 0.45f)
                    PillToastTone.WARNING -> semantic.warning.copy(alpha = 0.5f)
                    PillToastTone.ERROR -> semantic.error.copy(alpha = 0.45f)
                    else -> MaterialTheme.colorScheme.outlineVariant
                },
                animationSpec = tween(durationMillis = 260, easing = morphEasing),
                label = "pill_toast_border",
            )
            val surfaceColor by animateColorAsState(
                targetValue = when (toast.tone) {
                    PillToastTone.SUCCESS -> semantic.successContainer
                    PillToastTone.WARNING -> semantic.warningContainer
                    PillToastTone.ERROR -> semantic.errorContainer
                    else -> MaterialTheme.colorScheme.surface
                },
                animationSpec = tween(durationMillis = 260, easing = morphEasing),
                label = "pill_toast_surface",
            )

            Surface(
                modifier = Modifier
                    .padding(horizontal = 16.dp)
                    .heightIn(min = 48.dp)
                    .testTag("bottom_pill_toast"),
                shape = CircleShape,
                color = surfaceColor,
                contentColor = MaterialTheme.colorScheme.onSurface,
                shadowElevation = 14.dp,
                border = BorderStroke(1.25.dp, borderColor),
            ) {
                Row(
                    modifier = Modifier
                        .animateContentSize(animationSpec = tween(durationMillis = 280, easing = morphEasing))
                        .padding(
                            horizontal = if (hasText) 22.dp else 12.dp,
                            vertical = 13.dp,
                        ),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(if (hasText) 12.dp else 0.dp),
                ) {
                    Box(
                        modifier = Modifier.size(24.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        AnimatedContent(
                            targetState = toast.tone,
                            transitionSpec = {
                                (fadeIn(tween(220, delayMillis = 40)) + scaleIn(initialScale = 0.6f, animationSpec = tween(220, delayMillis = 40)))
                                    .togetherWith(fadeOut(tween(140)) + scaleOut(targetScale = 0.6f, animationSpec = tween(140)))
                            },
                            label = "pill_toast_indicator",
                        ) { tone ->
                            when (tone) {
                                PillToastTone.SYNCING -> {
                                    CircularProgressIndicator(
                                        modifier = Modifier.size(19.dp),
                                        strokeWidth = 2.25.dp,
                                        color = ObsidianPurple,
                                    )
                                }

                                PillToastTone.SUCCESS -> {
                                    Icon(
                                        painter = painterResource(R.drawable.ic_pill_check),
                                        contentDescription = stringResource(R.string.pill_status_synced),
                                        tint = semantic.success,
                                        modifier = Modifier.size(21.dp),
                                    )
                                }

                                PillToastTone.WARNING -> {
                                    Icon(
                                        painter = painterResource(R.drawable.ic_pill_warning),
                                        contentDescription = stringResource(R.string.pill_status_warning),
                                        tint = semantic.warning,
                                        modifier = Modifier.size(21.dp),
                                    )
                                }

                                PillToastTone.ERROR -> {
                                    Icon(
                                        painter = painterResource(R.drawable.ic_pill_error),
                                        contentDescription = stringResource(R.string.pill_status_error),
                                        tint = semantic.error,
                                        modifier = Modifier.size(21.dp),
                                    )
                                }

                                PillToastTone.OFFLINE -> {
                                    Icon(
                                        painter = painterResource(R.drawable.ic_pill_plane),
                                        contentDescription = stringResource(R.string.pill_status_offline),
                                        tint = MaterialTheme.colorScheme.onSurface,
                                        modifier = Modifier.size(21.dp),
                                    )
                                }

                                PillToastTone.NEUTRAL -> {
                                    Box(
                                        modifier = Modifier
                                            .size(10.dp)
                                            .clip(CircleShape)
                                            .background(MaterialTheme.colorScheme.onSurfaceVariant),
                                    )
                                }
                            }
                        }
                    }

                    AnimatedContent(
                        targetState = toast.message,
                        transitionSpec = {
                            (fadeIn(tween(210, delayMillis = 45)) + slideInVertically(tween(210, delayMillis = 45)) { it / 4 })
                                .togetherWith(fadeOut(tween(130)) + slideOutVertically(tween(130)) { -it / 4 })
                        },
                        label = "pill_toast_label",
                    ) { message ->
                        if (message.isNotBlank()) {
                            Text(
                                text = message,
                                style = MaterialTheme.typography.bodyMedium.copy(
                                    fontSize = 15.sp,
                                    fontWeight = FontWeight.Medium,
                                ),
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                }
            }
        }
    }
}

enum class FeedbackTone {
    ERROR,
    WARNING,
}

@Composable
fun InlineFeedbackBanner(
    message: String,
    tone: FeedbackTone,
    modifier: Modifier = Modifier,
    title: String? = null,
    subtitle: String? = null,
    icon: ImageVector = if (tone == FeedbackTone.ERROR) Icons.Rounded.ErrorOutline else Icons.Rounded.WarningAmber,
    iconContentDescription: String = stringResource(if (tone == FeedbackTone.ERROR) R.string.common_error else R.string.common_warning),
    showBorder: Boolean = true,
    shape: Shape = MaterialTheme.shapes.medium,
    contentPadding: PaddingValues = PaddingValues(12.dp),
    maxLines: Int = Int.MAX_VALUE,
    onDismiss: (() -> Unit)? = null,
    actions: (@Composable RowScope.() -> Unit)? = null,
) {
    val semantic = ObsyncTheme.semantic
    val containerColor = when (tone) {
        FeedbackTone.ERROR -> semantic.errorContainer
        FeedbackTone.WARNING -> semantic.warningContainer
    }
    val contentColor = when (tone) {
        FeedbackTone.ERROR -> semantic.error
        FeedbackTone.WARNING -> semantic.warning
    }
    val border = if (showBorder) {
        BorderStroke(1.dp, contentColor.copy(alpha = 0.45f))
    } else {
        null
    }

    Surface(
        modifier = modifier.fillMaxWidth(),
        shape = shape,
        color = containerColor,
        border = border,
    ) {
        Column(
            modifier = Modifier.padding(contentPadding),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Icon(
                    imageVector = icon,
                    contentDescription = iconContentDescription,
                    tint = contentColor,
                    modifier = Modifier.size(18.dp),
                )
                Column(
                    modifier = Modifier.weight(1f),
                    verticalArrangement = Arrangement.spacedBy(2.dp),
                ) {
                    if (!title.isNullOrBlank()) {
                        Text(
                            text = title,
                            style = MaterialTheme.typography.titleSmall,
                            color = contentColor,
                        )
                    }
                    Text(
                        text = message,
                        style = MaterialTheme.typography.bodyMedium,
                        color = contentColor,
                        maxLines = maxLines,
                        overflow = TextOverflow.Ellipsis,
                    )
                    if (!subtitle.isNullOrBlank()) {
                        Text(
                            text = subtitle,
                            style = MaterialTheme.typography.labelSmall,
                            color = contentColor.copy(alpha = 0.85f),
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
                if (onDismiss != null) {
                    TextButton(
                        onClick = onDismiss,
                        modifier = Modifier.heightIn(min = 48.dp),
                    ) {
                        Text(stringResource(R.string.common_dismiss))
                    }
                }
            }
            if (actions != null) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    content = actions,
                )
            }
        }
    }
}

@Composable
fun EngineBadgePill(
    label: String,
    containerColor: androidx.compose.ui.graphics.Color,
    contentColor: androidx.compose.ui.graphics.Color,
    modifier: Modifier = Modifier,
) {
    Surface(
        modifier = modifier,
        shape = CircleShape,
        color = containerColor,
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall,
            color = contentColor,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp),
        )
    }
}

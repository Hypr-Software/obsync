package com.hypr.obsync.ui.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowRight
import androidx.compose.material.icons.rounded.MergeType
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.hypr.obsync.R
import com.hypr.obsync.data.prefs.ThemeMode
import com.hypr.obsync.feedback.FeedbackCue
import com.hypr.obsync.feedback.LocalTapticSoundEngine
import com.hypr.obsync.ui.theme.ObsyncTheme

@Composable
fun ObsyncEngineSummaryCard(
    autoResolvedCount: Int,
    pendingReviewCount: Int,
    totalSnapshotsCount: Int,
    onOpenEngineHub: () -> Unit,
    onOpenReview: () -> Unit,
) {
    val feedback = LocalTapticSoundEngine.current

    MonochromeCard(
        modifier = Modifier.testTag("card_obsync_engine"),
        contentPadding = PaddingValues(horizontal = 18.dp, vertical = 16.dp),
        onClick = {
            feedback?.play(FeedbackCue.ROCKER)
            onOpenEngineHub()
        },
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                modifier = Modifier.weight(1f),
            ) {
                Icon(
                    imageVector = Icons.Rounded.MergeType,
                    contentDescription = null,
                    tint = if (pendingReviewCount > 0) {
                        ObsyncTheme.semantic.warning
                    } else {
                        MaterialTheme.colorScheme.primary
                    },
                    modifier = Modifier.size(22.dp),
                )
                Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text(
                        text = stringResource(R.string.engine_hub_title),
                        style = MaterialTheme.typography.titleMedium,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Text(
                        text = stringResource(R.string.engine_hub_subtitle),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
            Icon(
                imageVector = Icons.AutoMirrored.Rounded.KeyboardArrowRight,
                contentDescription = stringResource(R.string.engine_card_open),
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }

        Spacer(modifier = Modifier.height(12.dp))

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            EngineStatPill(
                label = stringResource(R.string.engine_stat_auto),
                value = autoResolvedCount.toString(),
                accent = ObsyncTheme.semantic.success,
                modifier = Modifier.weight(1f),
            )
            EngineStatPill(
                label = stringResource(R.string.engine_stat_review),
                value = pendingReviewCount.toString(),
                accent = if (pendingReviewCount > 0) {
                    ObsyncTheme.semantic.warning
                } else {
                    MaterialTheme.colorScheme.onSurfaceVariant
                },
                modifier = Modifier.weight(1f),
            )
            EngineStatPill(
                label = stringResource(R.string.engine_stat_snapshots),
                value = totalSnapshotsCount.toString(),
                accent = MaterialTheme.colorScheme.onSurface,
                modifier = Modifier.weight(1f),
            )
        }

        Spacer(modifier = Modifier.height(12.dp))

        Button(
            onClick = {
                feedback?.play(FeedbackCue.ROCKER)
                onOpenReview()
            },
            shape = CircleShape,
            colors = if (pendingReviewCount > 0) {
                ButtonDefaults.buttonColors(
                    containerColor = ObsyncTheme.semantic.warning,
                    contentColor = ObsyncTheme.semantic.onWarning,
                )
            } else {
                ButtonDefaults.buttonColors()
            },
            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 0.dp),
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = 48.dp)
                .testTag("engine_card_review_button"),
        ) {
            Text(
                text = stringResource(R.string.engine_action_review_queue, pendingReviewCount),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

@Composable
private fun EngineStatPill(
    label: String,
    value: String,
    accent: Color,
    modifier: Modifier = Modifier,
) {
    Surface(
        modifier = modifier,
        shape = MaterialTheme.shapes.small,
        color = MaterialTheme.colorScheme.surfaceContainer,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
    ) {
        Column(
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            Text(
                text = value,
                style = MaterialTheme.typography.titleMedium,
                color = accent,
            )
            Text(
                text = label,
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

@Composable
fun ThemeModeSelectorRow(
    selectedMode: ThemeMode,
    onSelectMode: (ThemeMode) -> Unit,
    modifier: Modifier = Modifier,
) {
    val feedback = LocalTapticSoundEngine.current
    val options = listOf(
        ThemeMode.SYSTEM to R.string.engine_theme_system,
        ThemeMode.LIGHT to R.string.engine_theme_light,
        ThemeMode.DARK to R.string.engine_theme_dark,
    )

    Column(
        modifier = modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Column {
            Text(
                text = stringResource(R.string.engine_theme_title),
                style = MaterialTheme.typography.titleMedium,
            )
            Text(
                text = stringResource(R.string.engine_theme_desc),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        SingleChoiceSegmentedButtonRow(modifier = Modifier.fillMaxWidth()) {
            options.forEachIndexed { index, (mode, labelRes) ->
                SegmentedButton(
                    selected = selectedMode == mode,
                    onClick = {
                        feedback?.play(FeedbackCue.ROCKER)
                        onSelectMode(mode)
                    },
                    shape = SegmentedButtonDefaults.itemShape(index = index, count = options.size),
                    modifier = Modifier
                        .heightIn(min = 48.dp)
                        .testTag("theme_mode_${mode.name.lowercase()}"),
                ) {
                    Text(
                        text = stringResource(labelRes),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }
    }
}

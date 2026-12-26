package com.hypr.obsync.ui.components

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.ExpandLess
import androidx.compose.material.icons.rounded.ExpandMore
import androidx.compose.material.icons.rounded.FolderOpen
import androidx.compose.material.icons.rounded.History
import androidx.compose.material.icons.rounded.Restore
import androidx.compose.material.icons.rounded.WarningAmber
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.hypr.obsync.R
import com.hypr.obsync.data.local.ConflictSnapshotEntity
import com.hypr.obsync.engine.ConflictHunkType
import com.hypr.obsync.engine.ConflictResolutionStatus
import com.hypr.obsync.engine.HunkChoice
import com.hypr.obsync.engine.LocalFolderScanSummary
import com.hypr.obsync.engine.ManualResolutionAction
import com.hypr.obsync.engine.MergeHunk
import com.hypr.obsync.feedback.FeedbackCue
import com.hypr.obsync.feedback.LocalTapticSoundEngine
import com.hypr.obsync.ui.SnapshotFilter
import com.hypr.obsync.ui.theme.ObsyncTheme
import java.text.DateFormat
import java.util.Date

@Composable
fun ReviewQueueTab(
    pendingConflicts: List<ConflictSnapshotEntity>,
    isScanning: Boolean,
    lastScanSummary: LocalFolderScanSummary?,
    scanError: String,
    hunkSelections: Map<Long, Map<Int, HunkChoice>>,
    onComputeHunks: (ConflictSnapshotEntity) -> List<MergeHunk>,
    onSelectHunkChoice: (Long, Int, HunkChoice) -> Unit,
    onResolve: (ConflictSnapshotEntity, ManualResolutionAction) -> Unit,
    onLaunchFolderScan: () -> Unit,
) {
    val feedback = LocalTapticSoundEngine.current

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        item(key = "scanner_header") {
            Surface(
                shape = MaterialTheme.shapes.large,
                color = MaterialTheme.colorScheme.surfaceContainerLow,
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                modifier = Modifier.fillMaxWidth(),
            ) {
                Column(
                    modifier = Modifier.padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Text(
                        text = stringResource(R.string.engine_scan_folder),
                        style = MaterialTheme.typography.titleMedium,
                    )
                    Text(
                        text = stringResource(R.string.engine_scan_desc),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    OutlinedButton(
                        onClick = {
                            feedback?.play(FeedbackCue.ROCKER)
                            onLaunchFolderScan()
                        },
                        enabled = !isScanning,
                        shape = CircleShape,
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(min = 48.dp)
                            .testTag("engine_scan_folder_button"),
                    ) {
                        if (isScanning) {
                            CircularProgressIndicator(
                                modifier = Modifier.size(16.dp),
                                strokeWidth = 2.dp,
                            )
                            Spacer(modifier = Modifier.width(8.dp))
                            Text(stringResource(R.string.engine_scanning_folder))
                        } else {
                            Icon(
                                imageVector = Icons.Rounded.FolderOpen,
                                contentDescription = null,
                                modifier = Modifier.size(18.dp),
                            )
                            Spacer(modifier = Modifier.width(8.dp))
                            Text(stringResource(R.string.engine_scan_folder))
                        }
                    }

                    lastScanSummary?.let { summary ->
                        Text(
                            text = summary.message,
                            style = MaterialTheme.typography.labelSmall,
                            color = ObsyncTheme.semantic.success,
                        )
                    }
                    if (scanError.isNotBlank()) {
                        Text(
                            text = scanError,
                            style = MaterialTheme.typography.labelSmall,
                            color = ObsyncTheme.semantic.error,
                        )
                    }
                }
            }
        }

        if (pendingConflicts.isEmpty()) {
            item(key = "review_empty") {
                Surface(
                    shape = MaterialTheme.shapes.large,
                    color = MaterialTheme.colorScheme.surfaceContainerLow,
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(24.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.CheckCircle,
                            contentDescription = null,
                            tint = ObsyncTheme.semantic.success,
                            modifier = Modifier.size(36.dp),
                        )
                        Text(
                            text = stringResource(R.string.engine_review_empty_title),
                            style = MaterialTheme.typography.titleMedium,
                        )
                        Text(
                            text = stringResource(R.string.engine_review_empty_desc),
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            }
        } else {
            items(pendingConflicts, key = { it.id }) { snapshot ->
                ReviewConflictCard(
                    snapshot = snapshot,
                    hunks = remember(snapshot.id, snapshot.resolvedContent) { onComputeHunks(snapshot) },
                    selectedChoices = hunkSelections[snapshot.id].orEmpty(),
                    onSelectHunkChoice = { hunkId, choice -> onSelectHunkChoice(snapshot.id, hunkId, choice) },
                    onResolve = { action -> onResolve(snapshot, action) },
                )
            }
        }
    }
}

@Composable
private fun ReviewConflictCard(
    snapshot: ConflictSnapshotEntity,
    hunks: List<MergeHunk>,
    selectedChoices: Map<Int, HunkChoice>,
    onSelectHunkChoice: (Int, HunkChoice) -> Unit,
    onResolve: (ManualResolutionAction) -> Unit,
) {
    val feedback = LocalTapticSoundEngine.current
    var expanded by remember(snapshot.id) { mutableStateOf(true) }
    val conflictHunks = remember(hunks) { hunks.filter { it.type == ConflictHunkType.CONFLICT } }

    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .testTag("review_conflict_card_${snapshot.id}"),
        shape = MaterialTheme.shapes.large,
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        border = BorderStroke(1.dp, ObsyncTheme.semantic.warning.copy(alpha = 0.55f)),
    ) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(MaterialTheme.shapes.small)
                    .clickable {
                        feedback?.play(FeedbackCue.ROCKER)
                        expanded = !expanded
                    }
                    .padding(vertical = 2.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    modifier = Modifier.weight(1f),
                ) {
                    Icon(
                        imageVector = Icons.Rounded.WarningAmber,
                        contentDescription = null,
                        tint = ObsyncTheme.semantic.warning,
                        modifier = Modifier.size(18.dp),
                    )
                    Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Text(
                            text = snapshot.filePath,
                            style = MaterialTheme.typography.titleMedium,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                        )
                        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            EngineBadgePill(
                                label = snapshot.conflictTypeEnum.badgeLabel,
                                containerColor = ObsyncTheme.semantic.warningContainer,
                                contentColor = ObsyncTheme.semantic.warning,
                            )
                            EngineBadgePill(
                                label = snapshot.sourceEnum.name,
                                containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
                                contentColor = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                }
                Icon(
                    imageVector = if (expanded) Icons.Rounded.ExpandLess else Icons.Rounded.ExpandMore,
                    contentDescription = null,
                )
            }

            Text(
                text = snapshot.summary,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )

            AnimatedVisibility(visible = expanded) {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    if (conflictHunks.isNotEmpty() && !snapshot.isBinary) {
                        conflictHunks.forEachIndexed { idx, hunk ->
                            val choice = selectedChoices[hunk.id] ?: hunk.selectedChoice
                            HunkSelectorBlock(
                                index = idx + 1,
                                hunk = hunk,
                                selectedChoice = choice,
                                onSelect = { onSelectHunkChoice(hunk.id, it) },
                            )
                        }
                    } else {
                        SnapshotTextComparisonBox(
                            phoneLabel = stringResource(R.string.engine_label_phone_content),
                            phoneText = snapshot.currentContent,
                            desktopLabel = stringResource(R.string.engine_label_desktop_content),
                            desktopText = snapshot.incomingContent,
                        )
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        OutlinedButton(
                            onClick = {
                                feedback?.play(FeedbackCue.ROCKER)
                                onResolve(ManualResolutionAction.KEEP_PHONE)
                            },
                            shape = CircleShape,
                            modifier = Modifier
                                .weight(1f)
                                .heightIn(min = 48.dp)
                                .testTag("review_keep_phone_${snapshot.id}"),
                        ) {
                            Text(
                                text = stringResource(R.string.engine_keep_phone),
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                        OutlinedButton(
                            onClick = {
                                feedback?.play(FeedbackCue.ROCKER)
                                onResolve(ManualResolutionAction.KEEP_DESKTOP)
                            },
                            shape = CircleShape,
                            modifier = Modifier
                                .weight(1f)
                                .heightIn(min = 48.dp)
                                .testTag("review_keep_desktop_${snapshot.id}"),
                        ) {
                            Text(
                                text = stringResource(R.string.engine_keep_desktop),
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }

                    if (!snapshot.isBinary) {
                        Button(
                            onClick = {
                                feedback?.play(FeedbackCue.ROCKER)
                                onResolve(
                                    if (conflictHunks.isNotEmpty() && selectedChoices.isNotEmpty()) {
                                        ManualResolutionAction.APPLY_HUNKS
                                    } else {
                                        ManualResolutionAction.KEEP_BOTH
                                    },
                                )
                            },
                            shape = CircleShape,
                            modifier = Modifier
                                .fillMaxWidth()
                                .heightIn(min = 48.dp)
                                .testTag("review_apply_${snapshot.id}"),
                        ) {
                            Text(
                                text = stringResource(
                                    if (conflictHunks.isNotEmpty() && selectedChoices.isNotEmpty()) {
                                        R.string.engine_apply_hunks
                                    } else {
                                        R.string.engine_keep_both
                                    },
                                ),
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun HunkSelectorBlock(
    index: Int,
    hunk: MergeHunk,
    selectedChoice: HunkChoice,
    onSelect: (HunkChoice) -> Unit,
) {
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = MaterialTheme.shapes.medium,
        color = MaterialTheme.colorScheme.surfaceContainerLowest,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
    ) {
        Column(
            modifier = Modifier.padding(10.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Text(
                text = stringResource(R.string.engine_hunk_conflict_label, index),
                style = MaterialTheme.typography.labelMedium,
                color = ObsyncTheme.semantic.warning,
            )
            if (hunk.localLines.isNotEmpty()) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(MaterialTheme.shapes.extraSmall)
                        .background(ObsyncTheme.semantic.errorContainer.copy(alpha = 0.5f))
                        .padding(8.dp),
                ) {
                    Text(
                        text = hunk.localLines.joinToString("\n") { "- $it" },
                        style = MaterialTheme.typography.labelSmall,
                        color = ObsyncTheme.semantic.error,
                    )
                }
            }
            if (hunk.incomingLines.isNotEmpty()) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(MaterialTheme.shapes.extraSmall)
                        .background(ObsyncTheme.semantic.successContainer.copy(alpha = 0.5f))
                        .padding(8.dp),
                ) {
                    Text(
                        text = hunk.incomingLines.joinToString("\n") { "+ $it" },
                        style = MaterialTheme.typography.labelSmall,
                        color = ObsyncTheme.semantic.success,
                    )
                }
            }
            Row(
                modifier = Modifier.horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                FilterChip(
                    selected = selectedChoice == HunkChoice.PHONE,
                    onClick = { onSelect(HunkChoice.PHONE) },
                    label = { Text(stringResource(R.string.engine_hunk_phone)) },
                )
                FilterChip(
                    selected = selectedChoice == HunkChoice.DESKTOP,
                    onClick = { onSelect(HunkChoice.DESKTOP) },
                    label = { Text(stringResource(R.string.engine_hunk_desktop)) },
                )
                FilterChip(
                    selected = selectedChoice == HunkChoice.BOTH_PHONE_FIRST,
                    onClick = { onSelect(HunkChoice.BOTH_PHONE_FIRST) },
                    label = { Text(stringResource(R.string.engine_hunk_both)) },
                )
            }
        }
    }
}

@Composable
private fun SnapshotTextComparisonBox(
    phoneLabel: String,
    phoneText: String,
    desktopLabel: String,
    desktopText: String,
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(MaterialTheme.shapes.medium)
            .background(MaterialTheme.colorScheme.surfaceContainerLowest)
            .padding(10.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Text(text = phoneLabel, style = MaterialTheme.typography.labelSmall, color = ObsyncTheme.semantic.error)
        Text(
            text = phoneText.ifBlank { "(empty)" },
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurface,
        )
        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
        Text(text = desktopLabel, style = MaterialTheme.typography.labelSmall, color = ObsyncTheme.semantic.success)
        Text(
            text = desktopText.ifBlank { "(deleted / empty)" },
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurface,
        )
    }
}

@Composable
fun SnapshotsUndoTab(
    snapshots: List<ConflictSnapshotEntity>,
    filter: SnapshotFilter,
    onSelectFilter: (SnapshotFilter) -> Unit,
    onUndo: (ConflictSnapshotEntity) -> Unit,
) {
    val feedback = LocalTapticSoundEngine.current

    Column(modifier = Modifier.fillMaxSize()) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState())
                .padding(horizontal = 16.dp, vertical = 8.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            listOf(
                SnapshotFilter.ALL to R.string.engine_filter_all,
                SnapshotFilter.AUTO to R.string.engine_filter_auto,
                SnapshotFilter.REVIEWED to R.string.engine_filter_reviewed,
                SnapshotFilter.UNDONE to R.string.engine_filter_undone,
            ).forEach { (f, labelRes) ->
                FilterChip(
                    selected = filter == f,
                    onClick = {
                        feedback?.play(FeedbackCue.ROCKER)
                        onSelectFilter(f)
                    },
                    label = { Text(stringResource(labelRes)) },
                    modifier = Modifier.testTag("snapshot_filter_${f.name.lowercase()}"),
                )
            }
        }

        if (snapshots.isEmpty()) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(24.dp),
                contentAlignment = Alignment.Center,
            ) {
                Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Icon(
                        imageVector = Icons.Rounded.History,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.size(36.dp),
                    )
                    Text(
                        text = stringResource(R.string.engine_snapshots_empty_title),
                        style = MaterialTheme.typography.titleMedium,
                    )
                    Text(
                        text = stringResource(R.string.engine_snapshots_empty_desc),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        } else {
            LazyColumn(
                modifier = Modifier.fillMaxSize(),
                contentPadding = PaddingValues(16.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                items(snapshots, key = { it.id }) { item ->
                    SnapshotEntryCard(snapshot = item, onUndo = { onUndo(item) })
                }
            }
        }
    }
}

@Composable
private fun SnapshotEntryCard(
    snapshot: ConflictSnapshotEntity,
    onUndo: () -> Unit,
) {
    val feedback = LocalTapticSoundEngine.current
    var expanded by remember(snapshot.id) { mutableStateOf(false) }
    val timeLabel = remember(snapshot.createdAtMs) {
        DateFormat.getDateTimeInstance(DateFormat.SHORT, DateFormat.SHORT).format(Date(snapshot.createdAtMs))
    }

    val (statusLabelRes, statusBg, statusFg) = when (snapshot.statusEnum) {
        ConflictResolutionStatus.AUTO_RESOLVED -> Triple(
            R.string.engine_status_auto_resolved,
            ObsyncTheme.semantic.successContainer,
            ObsyncTheme.semantic.success,
        )

        ConflictResolutionStatus.NEEDS_REVIEW -> Triple(
            R.string.engine_status_needs_review,
            ObsyncTheme.semantic.warningContainer,
            ObsyncTheme.semantic.warning,
        )

        ConflictResolutionStatus.MANUALLY_RESOLVED -> Triple(
            R.string.engine_status_manually_resolved,
            MaterialTheme.colorScheme.surfaceContainerHigh,
            MaterialTheme.colorScheme.onSurface,
        )

        ConflictResolutionStatus.UNDONE -> Triple(
            R.string.engine_status_undone,
            ObsyncTheme.semantic.errorContainer,
            ObsyncTheme.semantic.error,
        )
    }

    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .testTag("snapshot_entry_card_${snapshot.id}"),
        shape = MaterialTheme.shapes.large,
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
    ) {
        Column(
            modifier = Modifier.padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(MaterialTheme.shapes.small)
                    .clickable {
                        feedback?.play(FeedbackCue.ROCKER)
                        expanded = !expanded
                    },
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text(
                        text = snapshot.filePath,
                        style = MaterialTheme.typography.titleMedium,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        EngineBadgePill(
                            label = stringResource(statusLabelRes),
                            containerColor = statusBg,
                            contentColor = statusFg,
                        )
                        EngineBadgePill(
                            label = snapshot.conflictTypeEnum.badgeLabel,
                            containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
                            contentColor = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        Text(
                            text = timeLabel,
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
                Icon(
                    imageVector = if (expanded) Icons.Rounded.ExpandLess else Icons.Rounded.ExpandMore,
                    contentDescription = null,
                )
            }

            Text(
                text = "${snapshot.strategyLabel} · ${snapshot.summary}",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )

            AnimatedVisibility(visible = expanded) {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    SnapshotTextComparisonBox(
                        phoneLabel = stringResource(R.string.engine_label_phone_content),
                        phoneText = snapshot.currentContent,
                        desktopLabel = stringResource(R.string.engine_label_resolved_content),
                        desktopText = snapshot.resolvedContent,
                    )
                    if (snapshot.canUndo) {
                        OutlinedButton(
                            onClick = {
                                feedback?.play(FeedbackCue.UNDO)
                                onUndo()
                            },
                            shape = CircleShape,
                            modifier = Modifier
                                .fillMaxWidth()
                                .heightIn(min = 48.dp)
                                .testTag("snapshot_undo_${snapshot.id}"),
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.Restore,
                                contentDescription = null,
                                modifier = Modifier.size(18.dp),
                            )
                            Spacer(modifier = Modifier.width(8.dp))
                            Text(stringResource(R.string.engine_snapshot_undo))
                        }
                    } else {
                        Text(
                            text = stringResource(R.string.engine_snapshot_undone),
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            }
        }
    }
}

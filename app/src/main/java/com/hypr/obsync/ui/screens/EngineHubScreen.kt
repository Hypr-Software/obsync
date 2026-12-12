package com.hypr.obsync.ui.screens

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.DeleteSweep
import androidx.compose.material3.Badge
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SecondaryTabRow
import androidx.compose.material3.Surface
import androidx.compose.material3.Tab
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.hypr.obsync.R
import com.hypr.obsync.data.local.ConflictSnapshotEntity
import com.hypr.obsync.engine.HunkChoice
import com.hypr.obsync.engine.ManualResolutionAction
import com.hypr.obsync.engine.MergeHunk
import com.hypr.obsync.feedback.FeedbackCue
import com.hypr.obsync.feedback.LocalTapticSoundEngine
import com.hypr.obsync.ui.ObsyncEngineUiState
import com.hypr.obsync.ui.SnapshotFilter
import com.hypr.obsync.ui.components.GitGuideTab
import com.hypr.obsync.ui.components.ReviewQueueTab
import com.hypr.obsync.ui.components.SnapshotsUndoTab
import com.hypr.obsync.ui.theme.ObsyncTheme

enum class EngineHubTab(val titleRes: Int) {
    REVIEW(R.string.engine_tab_review),
    SNAPSHOTS(R.string.engine_tab_snapshots),
    GUIDE(R.string.engine_tab_guide),
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun EngineHubScreen(
    engineState: ObsyncEngineUiState,
    activeTab: EngineHubTab,
    onSelectTab: (EngineHubTab) -> Unit,
    onBack: () -> Unit,
    onLaunchFolderScan: () -> Unit,
    onComputeHunks: (ConflictSnapshotEntity) -> List<MergeHunk>,
    onSelectHunkChoice: (Long, Int, HunkChoice) -> Unit,
    onResolveSnapshot: (ConflictSnapshotEntity, ManualResolutionAction) -> Unit,
    onUndoSnapshot: (ConflictSnapshotEntity) -> Unit,
    onClearSnapshots: () -> Unit,
    onSelectFilter: (SnapshotFilter) -> Unit,
    onSetWindowsGuide: (Boolean) -> Unit,
    onToggleAutoNormalize: (Boolean) -> Unit,
    onRefreshGitConfig: () -> Unit,
    onApplyGitConfig: () -> Unit,
    onDismissStatus: () -> Unit,
    modifier: Modifier = Modifier,
) {
    BackHandler(onBack = onBack)
    val feedback = LocalTapticSoundEngine.current

    Surface(
        modifier = modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background),
        color = MaterialTheme.colorScheme.background,
    ) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Top + WindowInsetsSides.Horizontal))
                .navigationBarsPadding()
                .imePadding(),
            contentAlignment = Alignment.TopCenter,
        ) {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .widthIn(max = 680.dp),
            ) {
                // Header
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 8.dp, vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier.weight(1f),
                    ) {
                        IconButton(
                            onClick = {
                                feedback?.play(FeedbackCue.UNDO)
                                onBack()
                            },
                            modifier = Modifier.testTag("engine_hub_back_button"),
                        ) {
                            Icon(
                                imageVector = Icons.AutoMirrored.Rounded.ArrowBack,
                                contentDescription = stringResource(R.string.common_back),
                            )
                        }
                        Column {
                            Text(
                                text = stringResource(R.string.engine_hub_title),
                                style = MaterialTheme.typography.headlineSmall,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                            Text(
                                text = stringResource(R.string.engine_hub_subtitle),
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }

                    if (activeTab == EngineHubTab.SNAPSHOTS && engineState.allSnapshots.isNotEmpty()) {
                        IconButton(
                            onClick = {
                                feedback?.play(FeedbackCue.ROCKER)
                                onClearSnapshots()
                            },
                            modifier = Modifier.testTag("engine_clear_snapshots_button"),
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.DeleteSweep,
                                contentDescription = stringResource(R.string.engine_snapshot_clear),
                            )
                        }
                    }
                }

                // Segmented M3 Tabs
                SecondaryTabRow(
                    selectedTabIndex = activeTab.ordinal,
                    containerColor = MaterialTheme.colorScheme.background,
                ) {
                    EngineHubTab.entries.forEach { tab ->
                        Tab(
                            selected = activeTab == tab,
                            onClick = {
                                feedback?.play(FeedbackCue.ROCKER)
                                onSelectTab(tab)
                            },
                            modifier = Modifier
                                .heightIn(min = 48.dp)
                                .testTag("engine_tab_${tab.name.lowercase()}"),
                            text = {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                                ) {
                                    Text(
                                        text = stringResource(tab.titleRes),
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                    if (tab == EngineHubTab.REVIEW && engineState.pendingReviewCount > 0) {
                                        Badge(
                                            containerColor = ObsyncTheme.semantic.warning,
                                            contentColor = ObsyncTheme.semantic.onWarning,
                                        ) {
                                            Text(engineState.pendingReviewCount.toString())
                                        }
                                    }
                                }
                            },
                        )
                    }
                }

                // Transient status feedback strip
                AnimatedVisibility(
                    visible = engineState.statusMessage.isNotBlank(),
                    enter = fadeIn(),
                    exit = fadeOut(),
                ) {
                    Surface(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 16.dp, vertical = 8.dp),
                        shape = MaterialTheme.shapes.small,
                        color = MaterialTheme.colorScheme.surfaceContainerHigh,
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(start = 12.dp, end = 4.dp, top = 4.dp, bottom = 4.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween,
                        ) {
                            Text(
                                text = engineState.statusMessage,
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurface,
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f),
                            )
                            IconButton(
                                onClick = onDismissStatus,
                                modifier = Modifier.testTag("engine_dismiss_status_button"),
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.Close,
                                    contentDescription = stringResource(R.string.common_dismiss),
                                    modifier = Modifier.size(16.dp),
                                )
                            }
                        }
                    }
                }

                Spacer(modifier = Modifier.height(4.dp))

                Box(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxWidth(),
                ) {
                    when (activeTab) {
                        EngineHubTab.REVIEW -> ReviewQueueTab(
                            pendingConflicts = engineState.pendingReview,
                            isScanning = engineState.isScanningFolder,
                            lastScanSummary = engineState.lastScanSummary,
                            scanError = engineState.scanError,
                            hunkSelections = engineState.hunkSelections,
                            onComputeHunks = onComputeHunks,
                            onSelectHunkChoice = onSelectHunkChoice,
                            onResolve = onResolveSnapshot,
                            onLaunchFolderScan = onLaunchFolderScan,
                        )

                        EngineHubTab.SNAPSHOTS -> SnapshotsUndoTab(
                            snapshots = engineState.filteredSnapshots,
                            filter = engineState.snapshotFilter,
                            onSelectFilter = onSelectFilter,
                            onUndo = onUndoSnapshot,
                        )

                        EngineHubTab.GUIDE -> GitGuideTab(
                            configState = engineState.gitConfig,
                            isApplying = engineState.isApplyingGitConfig,
                            isWindows = engineState.isWindowsGuide,
                            autoNormalizeCrlf = engineState.autoNormalizeLineEndings,
                            onSetWindows = onSetWindowsGuide,
                            onToggleAutoNormalize = onToggleAutoNormalize,
                            onRefreshConfig = onRefreshGitConfig,
                            onApplyHardenedConfig = onApplyGitConfig,
                        )
                    }
                }
            }
        }
    }
}

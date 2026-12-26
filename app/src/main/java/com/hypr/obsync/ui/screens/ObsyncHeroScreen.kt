package com.hypr.obsync.ui.screens

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.BugReport
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.Info
import androidx.compose.material.icons.rounded.Lightbulb
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shadow
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.hypr.obsync.R
import com.hypr.obsync.config.DistributionConfig
import com.hypr.obsync.data.github.GitHubRepoDto
import com.hypr.obsync.data.local.VaultSyncStatus
import com.hypr.obsync.data.prefs.ThemeMode
import com.hypr.obsync.feedback.FeedbackCue
import com.hypr.obsync.feedback.LocalTapticSoundEngine
import com.hypr.obsync.git.ConflictEntry
import com.hypr.obsync.git.ConflictResolutionChoice
import com.hypr.obsync.ui.ObsyncUiState
import com.hypr.obsync.ui.components.AsciiStreamHeroBackground
import com.hypr.obsync.ui.components.AsciiStreamMode
import com.hypr.obsync.ui.components.ConflictResolverSheet
import com.hypr.obsync.ui.components.GitBinaryErrorCard
import com.hypr.obsync.ui.components.GitHubAuthAndRepoSheet
import com.hypr.obsync.ui.components.GitHubAuthRenewalCard
import com.hypr.obsync.ui.components.GitignoreNavCard
import com.hypr.obsync.ui.components.ObsyncEngineSummaryCard
import com.hypr.obsync.ui.components.OptionsCard
import com.hypr.obsync.ui.components.OverlayCardDrawer
import com.hypr.obsync.ui.components.PermissionsSetupCard
import com.hypr.obsync.ui.components.RepoSetupCard
import com.hypr.obsync.ui.components.RepoStateCard
import com.hypr.obsync.ui.components.SyncHistoryNavCard
import com.hypr.obsync.ui.theme.EmberMuted
import com.hypr.obsync.ui.theme.ErrorDark
import com.hypr.obsync.ui.theme.HeroCanvasBlack
import com.hypr.obsync.ui.theme.ObsidianLavender
import com.hypr.obsync.ui.theme.ObsyncTheme
import com.hypr.obsync.ui.theme.PaperWhite
import com.hypr.obsync.ui.theme.Zinc400
import com.hypr.obsync.util.ExternalIntentLauncher

@Composable
fun ObsyncHeroScreen(
    uiState: ObsyncUiState,
    onToggleMaster: (Boolean) -> Unit,
    onOpenGitHubSheet: () -> Unit,
    onDismissGitHubSheet: () -> Unit,
    onOpenGitHubRenewalPage: () -> Unit,
    onCompleteGitHubRenewalPage: () -> Unit,
    onLaunchFolderPicker: () -> Unit,
    onCloneNowClick: () -> Unit,
    onRequestStorageAccess: () -> Unit,
    onRequestBatteryOptimization: () -> Unit,
    onRequestAccessibility: () -> Unit,
    onDismissPermissionFeedback: () -> Unit,
    onRetryGitCheck: () -> Unit,
    onManualPull: () -> Unit,
    onManualPush: () -> Unit,
    onManualSync: () -> Unit,
    onOpenConflictResolver: () -> Unit,
    onDismissConflictResolver: () -> Unit,
    onResolveConflict: (ConflictEntry, ConflictResolutionChoice) -> Unit,
    onToggleGitignorePattern: (String, Boolean) -> Unit,
    onToggleBatteryOptimization: (Boolean) -> Unit = {},
    onSoundEffectsChange: (Boolean) -> Unit,
    onHapticsChange: (Boolean) -> Unit,
    onRemoveObsync: (Boolean) -> Unit,
    onSignOut: () -> Unit,
    onClearSyncLogs: () -> Unit,
    onSignInWithGitHub: () -> Unit,
    onOpenGitHubRepoPicker: () -> Unit,
    onSignInWithPat: (String) -> Unit,
    onRefreshRepos: () -> Unit,
    onSearchQueryChange: (String) -> Unit,
    onSelectRepo: (GitHubRepoDto) -> Unit,
    onRetryRepoValidation: (GitHubRepoDto) -> Unit,
    onConfirmValidatedRepo: () -> Unit,
    onToggleSubfolder: (Boolean) -> Unit,
    engineAutoResolvedCount: Int = 0,
    enginePendingReviewCount: Int = 0,
    engineTotalSnapshotsCount: Int = 0,
    onOpenEngineHub: (EngineHubTab) -> Unit = {},
    onOpenGitignore: () -> Unit = {},
    onOpenSyncHistory: () -> Unit = {},
    onOpenGitHubRenewalRoute: () -> Unit = onOpenGitHubRenewalPage,
    onOpenSuggestFeature: () -> Unit = {},
    onOpenReportBug: () -> Unit = {},
    onOpenAbout: () -> Unit = {},
    onThemeModeChange: (ThemeMode) -> Unit = {},
    modifier: Modifier = Modifier,
) {
    var showRemoveDialog by remember { mutableStateOf(false) }
    var deleteLocalFilesOnRemove by remember { mutableStateOf(false) }
    var pillBlurRect by remember { mutableStateOf<Rect?>(null) }
    val feedback = LocalTapticSoundEngine.current

    val cards = mutableListOf<@Composable () -> Unit>()
    if (uiState.showGitHubAuthRenewalCard) {
        cards += {
            GitHubAuthRenewalCard(
                username = uiState.settings.githubUsername,
                isSignedIn = uiState.settings.isSignedIn,
                vaultRepoName = uiState.activeVault?.repoFullName.orEmpty(),
                onRenewClick = {
                    onOpenGitHubRenewalPage()
                    onOpenGitHubRenewalRoute()
                },
            )
        }
    }
    if (uiState.showGitBinaryErrorBanner) {
        cards += {
            GitBinaryErrorCard(
                diagnostic = uiState.systemStatus.gitDiagnostic,
                onRetry = onRetryGitCheck,
            )
        }
    }
    if (uiState.showRepoSetupCard) {
        cards += {
            RepoSetupCard(
                uiState = uiState,
                onOpenGitHubSheet = onOpenGitHubSheet,
                onSelectFolderClick = onLaunchFolderPicker,
                onRequestStorageAccess = onRequestStorageAccess,
                onCloneNowClick = onCloneNowClick,
            )
        }
    }
    if (uiState.showPermissionsCard) {
        cards += {
            PermissionsSetupCard(
                status = uiState.systemStatus,
                permissionsErrorMessage = uiState.permissionsErrorMessage,
                permissionWarningMessage = uiState.permissionWarningMessage,
                permissionWarningKey = uiState.permissionWarningKey,
                onRequestBatteryOptimization = onRequestBatteryOptimization,
                onRequestAccessibility = onRequestAccessibility,
                onRequestStorageAccess = onRequestStorageAccess,
                onDismissPermissionFeedback = onDismissPermissionFeedback,
            )
        }
    }
    uiState.activeVault?.let { vault ->
        cards += {
            RepoStateCard(
                vault = vault,
                masterEnabled = uiState.isMasterActive,
                isSyncing = uiState.isSyncingNow,
                activeSyncTrigger = uiState.activeSyncTrigger,
                activeSyncPhase = uiState.activeSyncPhase,
                isCheckingRemote = uiState.isCheckingRemote,
                localOutgoingCount = maxOf(
                    vault.pendingChangesCount,
                    uiState.maintenance.localOutgoingCount,
                ),
                remoteIncomingCount = uiState.maintenance.remoteIncomingCount,
                conflictCount = uiState.maintenance.conflicts.size,
                onManualPull = onManualPull,
                onManualPush = onManualPush,
                onManualSync = onManualSync,
                onOpenConflictResolver = onOpenConflictResolver,
            )
        }
    }
    if (!uiState.isCloneMissing) {
        cards += {
            GitignoreNavCard(
                activePatterns = uiState.maintenance.gitignorePatterns,
                onClick = onOpenGitignore,
            )
        }
    }
    cards += {
        SyncHistoryNavCard(
            logCount = uiState.syncLogs.size,
            onClick = onOpenSyncHistory,
        )
    }
    cards += {
        ObsyncEngineSummaryCard(
            autoResolvedCount = engineAutoResolvedCount,
            pendingReviewCount = enginePendingReviewCount,
            totalSnapshotsCount = engineTotalSnapshotsCount,
            onOpenEngineHub = { onOpenEngineHub(EngineHubTab.REVIEW) },
            onOpenReview = { onOpenEngineHub(EngineHubTab.REVIEW) },
        )
    }
    cards += {
        OptionsCard(
            soundEffectsEnabled = uiState.settings.soundEffectsEnabled,
            hapticsEnabled = uiState.settings.hapticsEnabled,
            isBatteryOptimizationIgnored = uiState.systemStatus.isBatteryOptimizationIgnored,
            recentProcessKillCount = uiState.settings.lastProcessKillCount,
            themeMode = uiState.settings.themeMode,
            onSoundEffectsChange = onSoundEffectsChange,
            onHapticsChange = onHapticsChange,
            onToggleBatteryOptimization = onToggleBatteryOptimization,
            onThemeModeChange = onThemeModeChange,
        )
    }
    cards += {
        val context = LocalContext.current
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(top = 4.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            if (DistributionConfig.isGitHubDist) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    modifier = Modifier
                        .clip(CircleShape)
                        .minimumInteractiveComponentSize()
                        .clickable(
                            role = Role.Button,
                            onClick = {
                                feedback?.play(FeedbackCue.ROCKER)
                                ExternalIntentLauncher.openUrlInCustomTab(
                                    context,
                                    DistributionConfig.GITHUB_ISSUES_URL,
                                ) {}
                            },
                        )
                        .padding(horizontal = 20.dp, vertical = 12.dp)
                        .testTag("open_github_issues_button"),
                ) {
                    Icon(
                        imageVector = Icons.Rounded.BugReport,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.size(18.dp),
                    )
                    Text(
                        text = stringResource(R.string.hero_feedback_open_github),
                        style = MaterialTheme.typography.labelLarge,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            } else {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    modifier = Modifier
                        .clip(CircleShape)
                        .minimumInteractiveComponentSize()
                        .clickable(
                            role = Role.Button,
                            onClick = {
                                feedback?.play(FeedbackCue.ROCKER)
                                onOpenSuggestFeature()
                            },
                        )
                        .padding(horizontal = 20.dp, vertical = 12.dp)
                        .testTag("suggest_feature_button"),
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Lightbulb,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.size(18.dp),
                    )
                    Text(
                        text = stringResource(R.string.hero_suggest_feature),
                        style = MaterialTheme.typography.labelLarge,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    modifier = Modifier
                        .clip(CircleShape)
                        .minimumInteractiveComponentSize()
                        .clickable(
                            role = Role.Button,
                            onClick = {
                                feedback?.play(FeedbackCue.ROCKER)
                                onOpenReportBug()
                            },
                        )
                        .padding(horizontal = 20.dp, vertical = 12.dp)
                        .testTag("report_bug_button"),
                ) {
                    Icon(
                        imageVector = Icons.Rounded.BugReport,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.size(18.dp),
                    )
                    Text(
                        text = stringResource(R.string.hero_report_bug),
                        style = MaterialTheme.typography.labelLarge,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                modifier = Modifier
                    .clip(CircleShape)
                    .minimumInteractiveComponentSize()
                    .clickable(
                        role = Role.Button,
                        onClick = {
                            feedback?.play(FeedbackCue.ROCKER)
                            onOpenAbout()
                        },
                    )
                    .padding(horizontal = 20.dp, vertical = 12.dp)
                    .testTag("about_licenses_button"),
            ) {
                Icon(
                    imageVector = Icons.Rounded.Info,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.size(18.dp),
                )
                Text(
                    text = stringResource(R.string.hero_about_licenses),
                    style = MaterialTheme.typography.labelLarge,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                modifier = Modifier
                    .clip(CircleShape)
                    .minimumInteractiveComponentSize()
                    .clickable(
                        role = Role.Button,
                        onClick = {
                            feedback?.play(FeedbackCue.ROCKER)
                            deleteLocalFilesOnRemove = false
                            showRemoveDialog = true
                        },
                    )
                    .padding(horizontal = 20.dp, vertical = 12.dp)
                    .testTag("remove_obsync_text_button"),
            ) {
                Icon(
                    imageVector = Icons.Rounded.DeleteOutline,
                    contentDescription = null,
                    tint = ObsyncTheme.semantic.error.copy(alpha = 0.90f),
                    modifier = Modifier.size(18.dp),
                )
                Text(
                    text = stringResource(R.string.hero_remove_obsync),
                    style = MaterialTheme.typography.labelLarge,
                    color = ObsyncTheme.semantic.error.copy(alpha = 0.90f),
                )
            }
        }
    }

    val safeTop = WindowInsets.safeDrawing.asPaddingValues().calculateTopPadding()

    Box(
        modifier = modifier
            .fillMaxSize()
            .background(HeroCanvasBlack),
    ) {
        // 1. Vertical centered ASCII stream background
        AsciiStreamHeroBackground(
            mode = uiState.streamMode,
            modifier = Modifier.fillMaxSize(),
            blurRect = pillBlurRect,
        )

        // Subtle vertical vignette for legibility around app title & master toggle
        val vignetteBrush = remember {
            Brush.verticalGradient(
                colorStops = arrayOf(
                    0.0f to Color.Transparent,
                    0.36f to HeroCanvasBlack.copy(alpha = 0.28f),
                    0.72f to HeroCanvasBlack.copy(alpha = 0.60f),
                    1.0f to HeroCanvasBlack.copy(alpha = 0.85f),
                ),
            )
        }
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(vignetteBrush),
        )

        // 2. Hero Foreground: App title + compact pill Master Toggle just below title
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(top = safeTop),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Spacer(modifier = Modifier.height(44.dp))

            Text(
                text = stringResource(R.string.app_name),
                style = MaterialTheme.typography.displaySmall.copy(
                    fontSize = 34.sp,
                    fontWeight = FontWeight.Bold,
                    letterSpacing = (-0.8).sp,
                    shadow = Shadow(
                        color = HeroCanvasBlack.copy(alpha = 0.72f),
                        offset = Offset(0f, 3f),
                        blurRadius = 14f,
                    ),
                ),
                color = PaperWhite,
                modifier = Modifier.testTag("hero_app_title"),
            )

            Spacer(modifier = Modifier.height(14.dp))

            MasterSyncPillToggleButton(
                enabled = uiState.isMasterActive,
                isSetupComplete = uiState.isSetupComplete,
                streamMode = uiState.streamMode,
                hasGitError = uiState.activeVault?.statusEnum == VaultSyncStatus.ERROR,
                onToggle = { onToggleMaster(!uiState.isMasterActive) },
                onBoundsChanged = { pillBlurRect = it },
            )
        }

        // 3. Overlay draggable card drawer sitting cleanly over the hero
        OverlayCardDrawer(
            cards = cards,
            modifier = Modifier.fillMaxSize(),
        )
    }

    if (uiState.cloneDraft.isSheetVisible) {
        GitHubAuthAndRepoSheet(
            uiState = uiState,
            onSignInWithGitHub = onSignInWithGitHub,
            onOpenGitHubRepoPicker = onOpenGitHubRepoPicker,
            onSignInWithPat = onSignInWithPat,
            onSignOut = onSignOut,
            onRefreshRepos = onRefreshRepos,
            onSearchQueryChange = onSearchQueryChange,
            onSelectRepo = onSelectRepo,
            onRetryRepoValidation = onRetryRepoValidation,
            onConfirmValidatedRepo = onConfirmValidatedRepo,
            onToggleSubfolder = onToggleSubfolder,
            onDismiss = onDismissGitHubSheet,
        )
    }

    if (uiState.maintenance.isConflictSheetVisible) {
        ConflictResolverSheet(
            conflicts = uiState.maintenance.conflicts,
            resolvingPath = uiState.maintenance.resolvingConflictPath,
            onResolve = onResolveConflict,
            onDismiss = onDismissConflictResolver,
        )
    }

    if (showRemoveDialog) {
        AlertDialog(
            onDismissRequest = {
                feedback?.play(FeedbackCue.UNDO)
                showRemoveDialog = false
            },
            containerColor = MaterialTheme.colorScheme.surfaceContainer,
            title = { Text(stringResource(R.string.hero_remove_title)) },
            text = {
                Column(
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    Text(
                        text = stringResource(R.string.hero_remove_desc),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Column(
                        modifier = Modifier.selectableGroup(),
                        verticalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .heightIn(min = 48.dp)
                                .clip(MaterialTheme.shapes.small)
                                .selectable(
                                    selected = !deleteLocalFilesOnRemove,
                                    onClick = {
                                        feedback?.play(FeedbackCue.ROCKER)
                                        deleteLocalFilesOnRemove = false
                                    },
                                    role = Role.RadioButton,
                                )
                                .padding(horizontal = 4.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            RadioButton(
                                selected = !deleteLocalFilesOnRemove,
                                onClick = null,
                                modifier = Modifier.testTag("remove_keep_vault_radio"),
                            )
                            Text(
                                text = stringResource(R.string.hero_remove_leave),
                                style = MaterialTheme.typography.bodyLarge,
                            )
                        }

                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .heightIn(min = 48.dp)
                                .clip(MaterialTheme.shapes.small)
                                .selectable(
                                    selected = deleteLocalFilesOnRemove,
                                    onClick = {
                                        feedback?.play(FeedbackCue.ROCKER)
                                        deleteLocalFilesOnRemove = true
                                    },
                                    role = Role.RadioButton,
                                )
                                .padding(horizontal = 4.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            RadioButton(
                                selected = deleteLocalFilesOnRemove,
                                onClick = null,
                                modifier = Modifier.testTag("remove_delete_vault_radio"),
                            )
                            Column {
                                Text(
                                    text = stringResource(R.string.hero_remove_delete),
                                    style = MaterialTheme.typography.bodyLarge,
                                    color = ObsyncTheme.semantic.error,
                                )
                                uiState.activeVault?.localPath?.takeIf { it.isNotBlank() }?.let { path ->
                                    Text(
                                        text = path,
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                }
                            }
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        showRemoveDialog = false
                        onRemoveObsync(deleteLocalFilesOnRemove)
                    },
                    colors = ButtonDefaults.textButtonColors(
                        contentColor = ObsyncTheme.semantic.error,
                    ),
                    modifier = Modifier.testTag("confirm_remove_obsync_button"),
                ) {
                    Text(stringResource(R.string.hero_remove_proceed))
                }
            },
            dismissButton = {
                TextButton(
                    onClick = {
                        feedback?.play(FeedbackCue.UNDO)
                        showRemoveDialog = false
                    },
                    modifier = Modifier.testTag("cancel_remove_obsync_button"),
                ) {
                    Text(stringResource(R.string.common_cancel))
                }
            },
        )
    }
}

@Composable
private fun MasterSyncPillToggleButton(
    enabled: Boolean,
    isSetupComplete: Boolean,
    streamMode: AsciiStreamMode,
    hasGitError: Boolean,
    onToggle: () -> Unit,
    onBoundsChanged: (Rect) -> Unit,
) {
    val isActiveFlow = streamMode == AsciiStreamMode.ACTIVE_PULL || streamMode == AsciiStreamMode.ACTIVE_PUSH

    val buttonAlpha by animateFloatAsState(
        targetValue = if (isSetupComplete) 1f else 0.82f,
        animationSpec = tween(durationMillis = 240),
        label = "pill_alpha",
    )

    val targetRingColor = when {
        !isSetupComplete -> EmberMuted.copy(alpha = 0.80f)
        !enabled -> ErrorDark.copy(alpha = 0.88f)
        isActiveFlow -> ObsidianLavender
        hasGitError -> ErrorDark
        else -> PaperWhite.copy(alpha = 0.88f)
    }
    val ringColor by animateColorAsState(
        targetValue = targetRingColor,
        animationSpec = tween(durationMillis = 320),
        label = "pill_ring_color",
    )

    val targetLabelColor = when {
        !isSetupComplete -> Zinc400
        !enabled -> ErrorDark
        isActiveFlow -> ObsidianLavender
        hasGitError -> ErrorDark
        else -> PaperWhite
    }
    val labelColor by animateColorAsState(
        targetValue = targetLabelColor,
        animationSpec = tween(durationMillis = 320),
        label = "pill_label_color",
    )

    val targetContainerColor = when {
        !isSetupComplete -> HeroCanvasBlack.copy(alpha = 0.94f)
        !enabled || hasGitError -> HeroCanvasBlack.copy(alpha = 0.94f)
        else -> HeroCanvasBlack.copy(alpha = 0.92f)
    }
    val containerColor by animateColorAsState(
        targetValue = targetContainerColor,
        animationSpec = tween(durationMillis = 320),
        label = "pill_container_color",
    )

    val stateDescription = when {
        !isSetupComplete -> stringResource(R.string.master_state_off_setup)
        enabled -> stringResource(R.string.master_state_on)
        else -> stringResource(R.string.master_state_off)
    }

    val feedback = LocalTapticSoundEngine.current

    Surface(
        shape = CircleShape,
        color = containerColor,
        border = BorderStroke(
            width = 1.4.dp,
            color = ringColor.copy(alpha = ringColor.alpha * buttonAlpha),
        ),
        modifier = Modifier
            .defaultMinSize(minWidth = 96.dp, minHeight = 48.dp)
            .clip(CircleShape)
            .clickable(
                role = Role.Switch,
                onClickLabel = stringResource(
                    when {
                        !isSetupComplete -> R.string.master_onclick_complete
                        enabled -> R.string.master_onclick_off
                        else -> R.string.master_onclick_on
                    },
                ),
                onClick = {
                    if (isSetupComplete) {
                        onToggle()
                    } else {
                        feedback?.play(FeedbackCue.NUDGE)
                    }
                },
            )
            .semantics {
                contentDescription = stateDescription
            }
            .onGloballyPositioned { coords ->
                onBoundsChanged(coords.boundsInRoot())
            }
            .testTag("master_toggle_button"),
    ) {
        Box(
            modifier = Modifier.padding(horizontal = 24.dp, vertical = 10.dp),
            contentAlignment = Alignment.Center,
        ) {
            Text(
                text = stringResource(if (enabled) R.string.master_on else R.string.master_off),
                style = MaterialTheme.typography.titleMedium.copy(
                    fontSize = 15.sp,
                    fontWeight = FontWeight.SemiBold,
                    letterSpacing = 2.sp,
                ),
                color = labelColor.copy(alpha = buttonAlpha),
            )
        }
    }
}

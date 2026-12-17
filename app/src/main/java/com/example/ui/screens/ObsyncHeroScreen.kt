package com.example.ui.screens

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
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
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ButtonDefaults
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
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shadow
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.R
import com.example.data.github.GitHubRepoDto
import com.example.data.local.VaultSyncStatus
import com.example.feedback.FeedbackCue
import com.example.feedback.LocalTapticSoundEngine
import com.example.git.ConflictEntry
import com.example.git.ConflictResolutionChoice
import com.example.ui.ObsyncUiState
import com.example.ui.components.AsciiStreamHeroBackground
import com.example.ui.components.AsciiStreamMode
import com.example.ui.components.ConflictResolverSheet
import com.example.ui.components.GitBinaryErrorCard
import com.example.ui.components.GitHubAuthAndRepoSheet
import com.example.ui.components.GitHubAuthRenewalCard
import com.example.ui.components.GitHubAuthRenewalPage
import com.example.ui.components.GitignoreNavCard
import com.example.ui.components.GitignorePage
import com.example.ui.components.OptionsCard
import com.example.ui.components.OverlayCardDrawer
import com.example.ui.components.PermissionsSetupCard
import com.example.ui.components.RepoSetupCard
import com.example.ui.components.RepoStateCard
import com.example.ui.components.SyncHistoryNavCard
import com.example.ui.components.SyncHistoryPage
import com.example.ui.theme.EmberMuted
import com.example.ui.theme.HeroCanvasBlack
import com.example.ui.theme.ObsidianLavender
import com.example.ui.theme.ObsyncTheme
import com.example.ui.theme.PaperWhite

private enum class HeroSubPage {
    GITHUB_RENEWAL,
    GITIGNORE,
    SYNC_HISTORY,
}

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
    onAutoSyncChange: (Boolean) -> Unit,
    onSoundEffectsChange: (Boolean) -> Unit,
    onHapticsChange: (Boolean) -> Unit,
    onRemoveObsync: (Boolean) -> Unit,
    onSignOut: () -> Unit,
    onClearSyncLogs: () -> Unit,
    onSignInWithFirebaseGitHub: () -> Unit,
    onOpenGitHubRepoPicker: () -> Unit,
    onLinkGitHubAfterCollision: () -> Unit,
    onReauthenticateGitHub: () -> Unit,
    onDismissAuthCollision: () -> Unit,
    onSignInWithPat: (String) -> Unit,
    onRefreshRepos: () -> Unit,
    onSearchQueryChange: (String) -> Unit,
    onSelectRepo: (GitHubRepoDto) -> Unit,
    onRetryRepoValidation: (GitHubRepoDto) -> Unit,
    onConfirmValidatedRepo: () -> Unit,
    onToggleSubfolder: (Boolean) -> Unit,
    modifier: Modifier = Modifier,
) {
    var activeSubPage by remember { mutableStateOf<HeroSubPage?>(null) }
    var lastSubPage by remember { mutableStateOf(HeroSubPage.GITIGNORE) }
    var showRemoveDialog by remember { mutableStateOf(false) }
    var deleteLocalFilesOnRemove by remember { mutableStateOf(false) }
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
                    lastSubPage = HeroSubPage.GITHUB_RENEWAL
                    activeSubPage = HeroSubPage.GITHUB_RENEWAL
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
                onClick = {
                    lastSubPage = HeroSubPage.GITIGNORE
                    activeSubPage = HeroSubPage.GITIGNORE
                },
            )
        }
    }
    cards += {
        SyncHistoryNavCard(
            logCount = uiState.syncLogs.size,
            onClick = {
                lastSubPage = HeroSubPage.SYNC_HISTORY
                activeSubPage = HeroSubPage.SYNC_HISTORY
            },
        )
    }
    cards += {
        OptionsCard(
            autoSyncEnabled = uiState.settings.watcherEnabled,
            soundEffectsEnabled = uiState.settings.soundEffectsEnabled,
            hapticsEnabled = uiState.settings.hapticsEnabled,
            onAutoSyncChange = onAutoSyncChange,
            onSoundEffectsChange = onSoundEffectsChange,
            onHapticsChange = onHapticsChange,
        )
    }
    cards += {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .padding(top = 4.dp),
            contentAlignment = Alignment.Center,
        ) {
            Text(
                text = "Remove Obsync",
                style = MaterialTheme.typography.labelLarge,
                color = ObsyncTheme.semantic.error.copy(alpha = 0.90f),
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
            )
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
            Spacer(modifier = Modifier.height(20.dp))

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
            )
        }

        // 3. Overlay draggable card drawer sitting cleanly over the hero
        OverlayCardDrawer(
            cards = cards,
            modifier = Modifier.fillMaxSize(),
        )

        // 4. Slide-over dedicated pages (.gitignore & Sync History)
        AnimatedVisibility(
            visible = activeSubPage != null,
            enter = slideInHorizontally(
                animationSpec = spring(
                    dampingRatio = Spring.DampingRatioNoBouncy,
                    stiffness = Spring.StiffnessMediumLow,
                ),
                initialOffsetX = { fullWidth -> fullWidth },
            ) + fadeIn(animationSpec = tween(durationMillis = 160)),
            exit = slideOutHorizontally(
                animationSpec = spring(
                    dampingRatio = Spring.DampingRatioNoBouncy,
                    stiffness = Spring.StiffnessMediumLow,
                ),
                targetOffsetX = { fullWidth -> fullWidth },
            ) + fadeOut(animationSpec = tween(durationMillis = 160)),
        ) {
            val pageToShow = activeSubPage ?: lastSubPage
            when (pageToShow) {
                HeroSubPage.GITHUB_RENEWAL -> {
                    GitHubAuthRenewalPage(
                        uiState = uiState,
                        onSignInWithFirebaseGitHub = onSignInWithFirebaseGitHub,
                        onReauthenticateGitHub = onReauthenticateGitHub,
                        onLinkGitHubAfterCollision = onLinkGitHubAfterCollision,
                        onDismissAuthCollision = onDismissAuthCollision,
                        onSignInWithPat = onSignInWithPat,
                        onSignOut = onSignOut,
                        onOpenGitHubRepoPicker = onOpenGitHubRepoPicker,
                        onDone = {
                            onCompleteGitHubRenewalPage()
                            activeSubPage = null
                        },
                        onBack = {
                            feedback?.play(FeedbackCue.UNDO)
                            if (uiState.settings.isSignedIn && uiState.isGitHubAuthValid) {
                                onCompleteGitHubRenewalPage()
                            }
                            activeSubPage = null
                        },
                    )
                }

                HeroSubPage.GITIGNORE -> {
                    GitignorePage(
                        activePatterns = uiState.maintenance.gitignorePatterns,
                        isUpdating = uiState.maintenance.isUpdatingGitignore,
                        onTogglePattern = onToggleGitignorePattern,
                        onBack = {
                            feedback?.play(FeedbackCue.UNDO)
                            activeSubPage = null
                        },
                    )
                }

                HeroSubPage.SYNC_HISTORY -> {
                    SyncHistoryPage(
                        logs = uiState.syncLogs,
                        onClearLogs = onClearSyncLogs,
                        onBack = {
                            feedback?.play(FeedbackCue.UNDO)
                            activeSubPage = null
                        },
                    )
                }
            }
        }
    }

    if (uiState.cloneDraft.isSheetVisible) {
        GitHubAuthAndRepoSheet(
            uiState = uiState,
            onSignInWithFirebaseGitHub = onSignInWithFirebaseGitHub,
            onOpenGitHubRepoPicker = onOpenGitHubRepoPicker,
            onLinkGitHubAfterCollision = onLinkGitHubAfterCollision,
            onReauthenticateGitHub = onReauthenticateGitHub,
            onDismissAuthCollision = onDismissAuthCollision,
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
            title = { Text("Remove Obsync?") },
            text = {
                Column(
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    Text(
                        text = "Your vault will be unlinked and you will be signed out of GitHub.",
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
                                text = "Leave vault on this device",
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
                                    text = "Delete vault from this device",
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
                    Text("Proceed")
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
                    Text("Cancel")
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
) {
    val isActiveFlow = streamMode == AsciiStreamMode.ACTIVE_PULL || streamMode == AsciiStreamMode.ACTIVE_PUSH

    val buttonAlpha by animateFloatAsState(
        targetValue = if (isSetupComplete) 1f else 0.42f,
        animationSpec = tween(durationMillis = 240),
        label = "pill_alpha",
    )

    val targetRingColor = when {
        !isSetupComplete -> EmberMuted.copy(alpha = 0.65f)
        !enabled -> ObsyncTheme.semantic.error.copy(alpha = 0.85f)
        isActiveFlow -> ObsidianLavender
        hasGitError -> ObsyncTheme.semantic.error
        else -> PaperWhite.copy(alpha = 0.88f)
    }
    val ringColor by animateColorAsState(
        targetValue = targetRingColor,
        animationSpec = tween(durationMillis = 240),
        label = "pill_ring_color",
    )

    val targetLabelColor = when {
        !isSetupComplete -> EmberMuted
        !enabled -> ObsyncTheme.semantic.error
        isActiveFlow -> ObsidianLavender
        hasGitError -> ObsyncTheme.semantic.error
        else -> PaperWhite
    }
    val labelColor by animateColorAsState(
        targetValue = targetLabelColor,
        animationSpec = tween(durationMillis = 240),
        label = "pill_label_color",
    )

    val targetContainerColor = when {
        !isSetupComplete -> HeroCanvasBlack.copy(alpha = 0.55f)
        enabled -> PaperWhite.copy(alpha = 0.12f)
        else -> HeroCanvasBlack.copy(alpha = 0.78f)
    }
    val containerColor by animateColorAsState(
        targetValue = targetContainerColor,
        animationSpec = tween(durationMillis = 240),
        label = "pill_container_color",
    )

    val stateDescription = when {
        !isSetupComplete -> "Obsync off, complete setup first"
        enabled -> "Obsync on"
        else -> "Obsync off"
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
                onClickLabel = if (!isSetupComplete) {
                    "Complete setup before enabling sync"
                } else if (enabled) {
                    "Turn Obsync off"
                } else {
                    "Turn Obsync on"
                },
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
            .testTag("master_toggle_button"),
    ) {
        Box(
            modifier = Modifier.padding(horizontal = 24.dp, vertical = 10.dp),
            contentAlignment = Alignment.Center,
        ) {
            Text(
                text = if (enabled) "ON" else "OFF",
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

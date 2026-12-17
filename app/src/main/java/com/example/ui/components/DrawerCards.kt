package com.example.ui.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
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
import androidx.compose.material.icons.automirrored.rounded.ArrowForward
import androidx.compose.material.icons.rounded.AccessibilityNew
import androidx.compose.material.icons.rounded.ArrowDownward
import androidx.compose.material.icons.rounded.ArrowUpward
import androidx.compose.material.icons.rounded.BatteryChargingFull
import androidx.compose.material.icons.rounded.Cloud
import androidx.compose.material.icons.rounded.FolderOpen
import androidx.compose.material.icons.rounded.Key
import androidx.compose.material.icons.rounded.Sync
import androidx.compose.material.icons.rounded.WarningAmber
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.data.local.SyncTrigger
import com.example.data.local.VaultEntity
import com.example.data.local.VaultSyncStatus
import com.example.feedback.FeedbackCue
import com.example.feedback.LocalTapticSoundEngine
import com.example.git.SyncPhase
import com.example.sync.PillToastTone
import com.example.ui.ObsyncUiState
import com.example.ui.RepoValidationState
import com.example.ui.SystemStatusState
import com.example.ui.theme.ObsyncTheme

@Composable
fun GitHubAuthRenewalCard(
    username: String,
    isSignedIn: Boolean,
    vaultRepoName: String,
    onRenewClick: () -> Unit,
) {
    val feedback = LocalTapticSoundEngine.current

    MonochromeCard(
        modifier = Modifier.testTag("card_github_auth_renewal"),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                modifier = Modifier.weight(1f),
            ) {
                Icon(
                    imageVector = Icons.Rounded.Key,
                    contentDescription = "GitHub authorization lost",
                    tint = ObsyncTheme.semantic.warning,
                    modifier = Modifier.size(20.dp),
                )
                Text(
                    text = "GitHub Permission Lost",
                    style = MaterialTheme.typography.titleLarge,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            Spacer(modifier = Modifier.width(8.dp))
            SemanticStatePill(
                label = "Renew",
                tone = PillToastTone.ERROR,
            )
        }

        Spacer(modifier = Modifier.height(6.dp))

        val accountLabel = if (username.isNotBlank()) "@$username" else "your GitHub account"
        val description = when {
            isSignedIn && vaultRepoName.isNotBlank() ->
                "GitHub authorization for $accountLabel expired or was revoked. Renew permission to resume syncing $vaultRepoName."

            isSignedIn ->
                "GitHub authorization for $accountLabel expired or was revoked. Renew permission to keep syncing."

            vaultRepoName.isNotBlank() ->
                "Obsync is no longer authorized with GitHub. Renew permission to resume syncing $vaultRepoName."

            else ->
                "Obsync is no longer signed in to GitHub. Renew permission to connect and sync your vault."
        }
        Text(
            text = description,
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )

        Spacer(modifier = Modifier.height(14.dp))

        Button(
            onClick = {
                feedback?.play(FeedbackCue.ROCKER)
                onRenewClick()
            },
            shape = CircleShape,
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = 50.dp)
                .testTag("renew_github_auth_button"),
        ) {
            Text(
                text = "Renew Permission",
                style = MaterialTheme.typography.titleMedium,
            )
            Spacer(modifier = Modifier.width(8.dp))
            Icon(
                imageVector = Icons.AutoMirrored.Rounded.ArrowForward,
                contentDescription = null,
                modifier = Modifier.size(18.dp),
            )
        }
    }
}

@Composable
fun RepoSetupCard(
    uiState: ObsyncUiState,
    onOpenGitHubSheet: () -> Unit,
    onSelectFolderClick: () -> Unit,
    onRequestStorageAccess: () -> Unit,
    onCloneNowClick: () -> Unit,
) {
    val draft = uiState.cloneDraft
    val settings = uiState.settings
    val authInvalid = !settings.isSignedIn || !uiState.isGitHubAuthValid
    val selectedRepoName = draft.selectedRepo?.fullName ?: uiState.activeVault?.repoFullName.orEmpty()
    val isRepoValidated = uiState.repoValidation is RepoValidationState.Valid
    val hasStorageAccess = uiState.systemStatus.hasAllFilesAccess
    val needsGitHubInstallation = uiState.installationState.needsGitHubInstallation
    val isOAuthAppMisconfigured = uiState.installationState.isOAuthAppMisconfigured
    val feedback = LocalTapticSoundEngine.current

    MonochromeCard(
        modifier = Modifier.testTag("card_repo_setup"),
    ) {
        Text(
            text = "Repository Setup",
            style = MaterialTheme.typography.titleLarge,
        )
        Spacer(modifier = Modifier.height(4.dp))
        Text(
            text = when {
                authInvalid && !uiState.isGitHubAuthValid ->
                    "GitHub session expired. Refresh access to continue syncing."

                !settings.isSignedIn ->
                    "Sign in with GitHub and select your vault repository."

                isOAuthAppMisconfigured ->
                    "Unable to verify repository permissions. Retry or use a Personal Access Token."

                needsGitHubInstallation ->
                    "Select a repository on GitHub so Obsync can access your vault."

                !hasStorageAccess ->
                    "Storage access was revoked. Grant file access and select your vault folder to continue."

                draft.selectedRepo != null && !isRepoValidated ->
                    "Verify your selected repository, then pick a local folder to clone."

                else ->
                    "Connect your GitHub repository and local vault folder to finish cloning."
            },
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Spacer(modifier = Modifier.height(14.dp))

        Button(
            onClick = {
                feedback?.play(FeedbackCue.ROCKER)
                onOpenGitHubSheet()
            },
            enabled = !draft.isCloning,
            shape = CircleShape,
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = 50.dp)
                .testTag("setup_github_button"),
        ) {
            Icon(
                imageVector = Icons.Rounded.Cloud,
                contentDescription = null,
                modifier = Modifier.size(18.dp),
            )
            Spacer(modifier = Modifier.width(8.dp))
            Text(
                text = when {
                    settings.isSignedIn && !uiState.isGitHubAuthValid -> "GitHub · Refresh Session"
                    authInvalid -> "Sign in with GitHub"
                    needsGitHubInstallation -> "Select Repo on GitHub"
                    selectedRepoName.isNotBlank() && isRepoValidated -> "Verified · $selectedRepoName"
                    selectedRepoName.isNotBlank() -> "Verify · $selectedRepoName"
                    else -> "Connect Repository"
                },
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }

        Spacer(modifier = Modifier.height(10.dp))

        OutlinedButton(
            onClick = {
                feedback?.play(FeedbackCue.ROCKER)
                if (!hasStorageAccess) {
                    onRequestStorageAccess()
                } else {
                    onSelectFolderClick()
                }
            },
            enabled = !draft.isCloning,
            shape = CircleShape,
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = 50.dp)
                .testTag("setup_folder_button"),
        ) {
            if (draft.isCloning) {
                CircularProgressIndicator(
                    modifier = Modifier.size(18.dp),
                    strokeWidth = 2.dp,
                )
                Spacer(modifier = Modifier.width(8.dp))
                Text("Cloning Vault...")
            } else {
                Icon(
                    imageVector = Icons.Rounded.FolderOpen,
                    contentDescription = null,
                    modifier = Modifier.size(18.dp),
                )
                Spacer(modifier = Modifier.width(8.dp))
                Text(
                    text = when {
                        !hasStorageAccess -> "Grant Storage Access"
                        draft.selectedFolderPath.isNotBlank() -> "Folder · ${draft.effectiveTargetPath}"
                        else -> "Select Device Folder"
                    },
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }

        if (draft.selectedRepo != null && isRepoValidated && draft.selectedFolderPath.isNotBlank() && hasStorageAccess && !draft.isCloning) {
            Spacer(modifier = Modifier.height(10.dp))
            Button(
                onClick = {
                    feedback?.play(FeedbackCue.ROCKER)
                    onCloneNowClick()
                },
                shape = CircleShape,
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 48.dp)
                    .testTag("setup_clone_now_button"),
            ) {
                Text("Clone ${draft.selectedRepo.name}")
            }
        }

        if (draft.errorMessage.isNotBlank()) {
            Spacer(modifier = Modifier.height(10.dp))
            InlineFeedbackBanner(
                message = draft.errorMessage,
                tone = FeedbackTone.ERROR,
                iconContentDescription = "Setup error",
                showBorder = false,
            )
        }
    }
}

@Composable
fun PermissionsSetupCard(
    status: SystemStatusState,
    permissionsErrorMessage: String = "",
    permissionWarningMessage: String = "",
    onRequestBatteryOptimization: () -> Unit,
    onRequestAccessibility: () -> Unit,
    onRequestStorageAccess: () -> Unit,
    onDismissPermissionFeedback: () -> Unit = {},
) {
    MonochromeCard(
        modifier = Modifier.testTag("card_permissions_setup"),
    ) {
        Text(
            text = "Background Permissions",
            style = MaterialTheme.typography.titleLarge,
        )
        Spacer(modifier = Modifier.height(4.dp))
        Text(
            text = "Required so your notes stay synced without draining battery or losing edits when you leave Obsidian.",
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Spacer(modifier = Modifier.height(14.dp))

        Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
            if (permissionsErrorMessage.isNotBlank()) {
                InlineFeedbackBanner(
                    message = permissionsErrorMessage,
                    tone = FeedbackTone.ERROR,
                    iconContentDescription = "Permission error",
                    showBorder = false,
                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp),
                    onDismiss = onDismissPermissionFeedback,
                    modifier = Modifier.testTag("hero_permission_error_banner"),
                )
            }

            if (permissionWarningMessage.isNotBlank()) {
                InlineFeedbackBanner(
                    message = permissionWarningMessage,
                    tone = FeedbackTone.WARNING,
                    iconContentDescription = "Permission warning",
                    showBorder = false,
                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp),
                    onDismiss = onDismissPermissionFeedback,
                    modifier = Modifier.testTag("hero_permission_warning_banner"),
                )
            }
            if (!status.isBatteryOptimizationIgnored) {
                PermissionReasonItem(
                    icon = Icons.Rounded.BatteryChargingFull,
                    title = "Unrestricted Battery Usage",
                    reason = "Android stops background syncs after you close Obsidian unless battery optimization is disabled for Obsync.",
                    actionLabel = "Disable Battery Optimization",
                    testTag = "grant_battery_opt_button",
                    onClick = onRequestBatteryOptimization,
                )
            }

            if (!status.isAccessibilityEnabled) {
                PermissionReasonItem(
                    icon = Icons.Rounded.AccessibilityNew,
                    title = "Obsidian Focus Detection",
                    reason = "Lets Obsync detect the exact moment you open or exit Obsidian so it never wastes battery polling in the background.",
                    actionLabel = "Grant Accessibility Access",
                    testTag = "grant_accessibility_button",
                    onClick = onRequestAccessibility,
                )
            }

            if (!status.hasAllFilesAccess) {
                PermissionReasonItem(
                    icon = Icons.Rounded.FolderOpen,
                    title = "Vault File Access",
                    reason = "Allows Obsync to read and update plain Markdown files directly inside your shared Obsidian vault folder.",
                    actionLabel = "Grant All Files Access",
                    testTag = "grant_storage_access_button",
                    onClick = onRequestStorageAccess,
                )
            }
        }
    }
}

@Composable
private fun PermissionReasonItem(
    icon: ImageVector,
    title: String,
    reason: String,
    actionLabel: String,
    testTag: String,
    onClick: () -> Unit,
) {
    val feedback = LocalTapticSoundEngine.current
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = MaterialTheme.shapes.medium,
        color = MaterialTheme.colorScheme.surfaceContainer,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
    ) {
        Column(
            modifier = Modifier.padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Icon(
                    imageVector = icon,
                    contentDescription = title,
                    modifier = Modifier.size(18.dp),
                    tint = MaterialTheme.colorScheme.primary,
                )
                Text(
                    text = title,
                    style = MaterialTheme.typography.titleMedium,
                )
            }
            Text(
                text = reason,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            OutlinedButton(
                onClick = {
                    feedback?.play(FeedbackCue.ROCKER)
                    onClick()
                },
                shape = CircleShape,
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 48.dp)
                    .testTag(testTag),
            ) {
                Text(actionLabel)
            }
        }
    }
}

@Composable
fun RepoStateCard(
    vault: VaultEntity,
    masterEnabled: Boolean,
    isSyncing: Boolean,
    activeSyncTrigger: SyncTrigger?,
    activeSyncPhase: SyncPhase?,
    isCheckingRemote: Boolean,
    localOutgoingCount: Int,
    remoteIncomingCount: Int,
    conflictCount: Int,
    onManualPull: () -> Unit,
    onManualPush: () -> Unit,
    onManualSync: () -> Unit,
    onOpenConflictResolver: () -> Unit,
) {
    val isBusy = isSyncing || isCheckingRemote
    val isPulling = isSyncing && activeSyncTrigger == SyncTrigger.MANUAL_PULL
    val isPushing = isSyncing && activeSyncTrigger == SyncTrigger.MANUAL_PUSH
    val isFullSyncBusy = isBusy && !isPulling && !isPushing
    val feedback = LocalTapticSoundEngine.current
    val loadingLabel = when {
        activeSyncPhase == SyncPhase.PULL -> "Pulling Changes"
        activeSyncPhase == SyncPhase.PUSH -> "Pushing Changes"
        activeSyncPhase == SyncPhase.CHECKING || isCheckingRemote -> "Checking for Updates"
        else -> "Syncing..."
    }

    MonochromeCard(
        modifier = Modifier.testTag("card_repo_state"),
        contentPadding = PaddingValues(horizontal = 18.dp, vertical = 14.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = vault.repoFullName,
                    style = MaterialTheme.typography.titleLarge,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    text = "origin · ${vault.defaultBranch}",
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            Spacer(modifier = Modifier.width(12.dp))
            Row(
                modifier = Modifier
                    .semantics(mergeDescendants = true) {
                        contentDescription = "$localOutgoingCount outgoing changes, $remoteIncomingCount incoming changes"
                    }
                    .testTag("repo_sync_counters"),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Text(
                    text = "$localOutgoingCount↑",
                    style = MaterialTheme.typography.labelMedium,
                    color = if (localOutgoingCount > 0) {
                        MaterialTheme.colorScheme.onSurface
                    } else {
                        MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.55f)
                    },
                )
                Text(
                    text = "$remoteIncomingCount↓",
                    style = MaterialTheme.typography.labelMedium,
                    color = if (remoteIncomingCount > 0) {
                        MaterialTheme.colorScheme.onSurface
                    } else {
                        MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.55f)
                    },
                )
            }
        }

        if (conflictCount > 0) {
            Spacer(modifier = Modifier.height(10.dp))
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(MaterialTheme.shapes.medium)
                    .background(ObsyncTheme.semantic.warningContainer)
                    .padding(12.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Icon(
                        imageVector = Icons.Rounded.WarningAmber,
                        contentDescription = "Conflicts detected",
                        tint = ObsyncTheme.semantic.warning,
                        modifier = Modifier.size(18.dp),
                    )
                    Text(
                        text = "$conflictCount sync conflict cop${if (conflictCount == 1) "y" else "ies"} detected in vault",
                        style = MaterialTheme.typography.bodyMedium,
                        color = ObsyncTheme.semantic.warning,
                    )
                }
                Button(
                    onClick = {
                        feedback?.play(FeedbackCue.ROCKER)
                        onOpenConflictResolver()
                    },
                    shape = CircleShape,
                    colors = ButtonDefaults.buttonColors(
                        containerColor = ObsyncTheme.semantic.warning,
                        contentColor = ObsyncTheme.semantic.onWarning,
                    ),
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 44.dp)
                        .testTag("resolve_conflicts_button"),
                ) {
                    Text("Resolve Conflicts ($conflictCount)")
                }
            }
        }

        if (vault.statusEnum == VaultSyncStatus.ERROR && vault.lastErrorMessage.isNotBlank()) {
            Spacer(modifier = Modifier.height(10.dp))
            InlineFeedbackBanner(
                message = vault.lastErrorMessage,
                tone = FeedbackTone.ERROR,
                iconContentDescription = "Sync error",
                showBorder = false,
                contentPadding = PaddingValues(10.dp),
                maxLines = 2,
            )
        }

        Spacer(modifier = Modifier.height(12.dp))

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            OutlinedButton(
                onClick = {
                    if (!isBusy) {
                        feedback?.play(FeedbackCue.ROCKER)
                        onManualPull()
                    }
                },
                enabled = masterEnabled && !isBusy,
                shape = CircleShape,
                border = BorderStroke(
                    width = 1.dp,
                    color = if (masterEnabled && !isBusy) {
                        MaterialTheme.colorScheme.outline
                    } else {
                        MaterialTheme.colorScheme.outlineVariant
                    },
                ),
                colors = ButtonDefaults.outlinedButtonColors(
                    contentColor = MaterialTheme.colorScheme.onSurface,
                ),
                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 0.dp),
                modifier = Modifier
                    .weight(1f)
                    .heightIn(min = 48.dp)
                    .testTag("manual_pull_button"),
            ) {
                if (isPulling) {
                    CircularProgressIndicator(
                        modifier = Modifier.size(16.dp),
                        strokeWidth = 2.dp,
                    )
                    Spacer(modifier = Modifier.width(6.dp))
                    Text(
                        text = "Pulling...",
                        style = MaterialTheme.typography.labelLarge,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                } else {
                    Icon(
                        imageVector = Icons.Rounded.ArrowDownward,
                        contentDescription = null,
                        modifier = Modifier.size(17.dp),
                    )
                    Spacer(modifier = Modifier.width(6.dp))
                    Text(
                        text = "Pull",
                        style = MaterialTheme.typography.labelLarge,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }

            OutlinedButton(
                onClick = {
                    if (!isBusy) {
                        feedback?.play(FeedbackCue.ROCKER)
                        onManualPush()
                    }
                },
                enabled = masterEnabled && !isBusy,
                shape = CircleShape,
                border = BorderStroke(
                    width = 1.dp,
                    color = if (masterEnabled && !isBusy) {
                        MaterialTheme.colorScheme.outline
                    } else {
                        MaterialTheme.colorScheme.outlineVariant
                    },
                ),
                colors = ButtonDefaults.outlinedButtonColors(
                    contentColor = MaterialTheme.colorScheme.onSurface,
                ),
                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 0.dp),
                modifier = Modifier
                    .weight(1f)
                    .heightIn(min = 48.dp)
                    .testTag("manual_push_button"),
            ) {
                if (isPushing) {
                    CircularProgressIndicator(
                        modifier = Modifier.size(16.dp),
                        strokeWidth = 2.dp,
                    )
                    Spacer(modifier = Modifier.width(6.dp))
                    Text(
                        text = "Pushing...",
                        style = MaterialTheme.typography.labelLarge,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                } else {
                    Icon(
                        imageVector = Icons.Rounded.ArrowUpward,
                        contentDescription = null,
                        modifier = Modifier.size(17.dp),
                    )
                    Spacer(modifier = Modifier.width(6.dp))
                    Text(
                        text = "Push",
                        style = MaterialTheme.typography.labelLarge,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }

        Spacer(modifier = Modifier.height(10.dp))

        Button(
            onClick = {
                if (!isBusy) {
                    feedback?.play(FeedbackCue.ROCKER)
                    onManualSync()
                }
            },
            enabled = masterEnabled && !isBusy,
            shape = CircleShape,
            contentPadding = PaddingValues(horizontal = 16.dp, vertical = 0.dp),
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = 48.dp)
                .testTag("manual_sync_button"),
        ) {
            if (isFullSyncBusy) {
                CircularProgressIndicator(
                    modifier = Modifier.size(16.dp),
                    strokeWidth = 2.dp,
                    color = MaterialTheme.colorScheme.onPrimary,
                )
                Spacer(modifier = Modifier.width(8.dp))
                Text(
                    text = loadingLabel,
                    style = MaterialTheme.typography.labelLarge,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            } else {
                Icon(
                    imageVector = Icons.Rounded.Sync,
                    contentDescription = null,
                    modifier = Modifier.size(17.dp),
                )
                Spacer(modifier = Modifier.width(8.dp))
                Text(
                    text = if (masterEnabled) "Sync Now" else "Enable Master Toggle to Sync",
                    style = MaterialTheme.typography.labelLarge,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}

@Composable
fun OptionsCard(
    autoSyncEnabled: Boolean,
    soundEffectsEnabled: Boolean,
    hapticsEnabled: Boolean,
    onAutoSyncChange: (Boolean) -> Unit,
    onSoundEffectsChange: (Boolean) -> Unit,
    onHapticsChange: (Boolean) -> Unit,
) {
    MonochromeCard(
        modifier = Modifier.testTag("card_options"),
    ) {
        Text(
            text = "Options",
            style = MaterialTheme.typography.titleLarge,
        )
        Spacer(modifier = Modifier.height(12.dp))

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = "Auto Sync",
                    style = MaterialTheme.typography.titleMedium,
                )
                Text(
                    text = "Automatically pull when Obsidian opens and commit & push when you leave",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            Spacer(modifier = Modifier.width(12.dp))
            Switch(
                checked = autoSyncEnabled,
                onCheckedChange = onAutoSyncChange,
                modifier = Modifier.testTag("auto_sync_switch"),
            )
        }

        Spacer(modifier = Modifier.height(14.dp))
        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
        Spacer(modifier = Modifier.height(14.dp))

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = "Sound Effects",
                    style = MaterialTheme.typography.titleMedium,
                )
                Text(
                    text = "Play tactile audio cues for toggles, buttons, and sync events",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            Spacer(modifier = Modifier.width(12.dp))
            Switch(
                checked = soundEffectsEnabled,
                onCheckedChange = onSoundEffectsChange,
                modifier = Modifier.testTag("sound_effects_switch"),
            )
        }

        Spacer(modifier = Modifier.height(12.dp))

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = "Haptics",
                    style = MaterialTheme.typography.titleMedium,
                )
                Text(
                    text = "Synchronized crisp vibrations paired with UI and sync cues",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            Spacer(modifier = Modifier.width(12.dp))
            Switch(
                checked = hapticsEnabled,
                onCheckedChange = onHapticsChange,
                modifier = Modifier.testTag("haptics_switch"),
            )
        }
    }
}

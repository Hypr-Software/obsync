package com.hypr.obsync.ui.components

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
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
import androidx.compose.material.icons.rounded.Cloud
import androidx.compose.material.icons.rounded.FolderOpen
import androidx.compose.material.icons.rounded.Key
import androidx.compose.material.icons.rounded.Sync
import androidx.compose.material.icons.rounded.WarningAmber
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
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
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.hypr.obsync.R
import com.hypr.obsync.data.local.SyncTrigger
import com.hypr.obsync.data.local.VaultEntity
import com.hypr.obsync.data.local.VaultSyncStatus
import com.hypr.obsync.data.prefs.ThemeMode
import com.hypr.obsync.feedback.FeedbackCue
import com.hypr.obsync.feedback.LocalTapticSoundEngine
import com.hypr.obsync.git.SyncPhase
import com.hypr.obsync.sync.PillToastTone
import com.hypr.obsync.ui.ObsyncUiState
import com.hypr.obsync.ui.RepoValidationState
import com.hypr.obsync.ui.SystemStatusState
import com.hypr.obsync.ui.theme.ObsyncTheme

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
                    contentDescription = stringResource(R.string.github_auth_lost_icon),
                    tint = ObsyncTheme.semantic.warning,
                    modifier = Modifier.size(20.dp),
                )
                Text(
                    text = stringResource(R.string.github_permission_lost),
                    style = MaterialTheme.typography.titleLarge,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            Spacer(modifier = Modifier.width(8.dp))
            SemanticStatePill(
                label = stringResource(R.string.github_renew),
                tone = PillToastTone.ERROR,
            )
        }

        Spacer(modifier = Modifier.height(6.dp))

        val accountLabel = if (username.isNotBlank()) "@$username" else stringResource(R.string.github_renew_account)
        val description = when {
            isSignedIn && vaultRepoName.isNotBlank() ->
                stringResource(R.string.github_renew_desc_repo_expired, accountLabel, vaultRepoName)

            isSignedIn ->
                stringResource(R.string.github_renew_desc_expired, accountLabel)

            vaultRepoName.isNotBlank() ->
                stringResource(R.string.github_renew_desc_no_auth_repo, vaultRepoName)

            else ->
                stringResource(R.string.github_renew_desc_no_auth)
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
                text = stringResource(R.string.github_renew_permission),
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
            text = stringResource(R.string.repo_setup_title),
            style = MaterialTheme.typography.titleLarge,
        )
        Spacer(modifier = Modifier.height(4.dp))
        Text(
            text = when {
                authInvalid && !uiState.isGitHubAuthValid ->
                    stringResource(R.string.repo_setup_session_expired)

                !settings.isSignedIn ->
                    stringResource(R.string.repo_setup_sign_in)

                isOAuthAppMisconfigured ->
                    stringResource(R.string.repo_setup_oauth_misconfigured)

                needsGitHubInstallation ->
                    stringResource(R.string.repo_setup_needs_install)

                !hasStorageAccess ->
                    stringResource(R.string.repo_setup_storage_revoked)

                draft.selectedRepo != null && !isRepoValidated ->
                    stringResource(R.string.repo_setup_verify)

                else ->
                    stringResource(R.string.repo_setup_connect)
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
                    settings.isSignedIn && !uiState.isGitHubAuthValid -> stringResource(R.string.repo_setup_btn_refresh)
                    authInvalid -> stringResource(R.string.repo_setup_btn_sign_in)
                    needsGitHubInstallation -> stringResource(R.string.repo_setup_btn_select)
                    selectedRepoName.isNotBlank() && isRepoValidated -> stringResource(R.string.repo_setup_btn_verified, selectedRepoName)
                    selectedRepoName.isNotBlank() -> stringResource(R.string.repo_setup_btn_verify, selectedRepoName)
                    else -> stringResource(R.string.repo_setup_btn_connect)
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
                StatusMark(
                    status = StatusMarkStatus.RUNNING,
                    progress = draft.cloneProgressFraction,
                    label = stringResource(R.string.repo_setup_cloning),
                    color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.72f),
                    size = 18.dp,
                    strokeWidth = 2.dp,
                    textStyle = MaterialTheme.typography.labelLarge,
                )
            } else {
                Icon(
                    imageVector = Icons.Rounded.FolderOpen,
                    contentDescription = null,
                    modifier = Modifier.size(18.dp),
                )
                Spacer(modifier = Modifier.width(8.dp))
                Text(
                    text = when {
                        !hasStorageAccess -> stringResource(R.string.onboarding_grant_storage)
                        draft.selectedFolderPath.isNotBlank() -> stringResource(R.string.repo_setup_folder, draft.effectiveTargetPath)
                        else -> stringResource(R.string.repo_setup_select_folder)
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
                Text(stringResource(R.string.repo_setup_clone, draft.selectedRepo.name))
            }
        }

        if (draft.errorMessage.isNotBlank()) {
            Spacer(modifier = Modifier.height(10.dp))
            InlineFeedbackBanner(
                message = draft.errorMessage,
                tone = FeedbackTone.ERROR,
                iconContentDescription = stringResource(R.string.repo_setup_error_icon),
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
    permissionWarningKey: String? = null,
    onRequestBatteryOptimization: () -> Unit,
    onRequestAccessibility: () -> Unit,
    onRequestStorageAccess: () -> Unit,
    onDismissPermissionFeedback: () -> Unit = {},
) {
    MonochromeCard(
        modifier = Modifier.testTag("card_permissions_setup"),
    ) {
        Text(
            text = stringResource(R.string.permissions_title),
            style = MaterialTheme.typography.titleLarge,
        )
        Spacer(modifier = Modifier.height(4.dp))
        Text(
            text = stringResource(R.string.permissions_subtitle),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Spacer(modifier = Modifier.height(14.dp))

        Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
            if (permissionsErrorMessage.isNotBlank()) {
                InlineFeedbackBanner(
                    message = permissionsErrorMessage,
                    tone = FeedbackTone.ERROR,
                    iconContentDescription = stringResource(R.string.permission_error_icon),
                    showBorder = false,
                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp),
                    onDismiss = onDismissPermissionFeedback,
                    modifier = Modifier.testTag("hero_permission_error_banner"),
                )
            }

            if (!status.isAccessibilityEnabled) {
                PermissionReasonItem(
                    icon = Icons.Rounded.AccessibilityNew,
                    title = stringResource(R.string.permission_focus_title),
                    reason = stringResource(R.string.permission_focus_desc_drawer),
                    warningMessage = permissionWarningMessage.takeIf { permissionWarningKey == "accessibility" },
                    actionLabel = stringResource(R.string.permission_focus_action_drawer),
                    testTag = "grant_accessibility_button",
                    onClick = onRequestAccessibility,
                )
            }

            if (!status.hasAllFilesAccess) {
                PermissionReasonItem(
                    icon = Icons.Rounded.FolderOpen,
                    title = stringResource(R.string.permission_file_access_title),
                    reason = stringResource(R.string.permission_file_access_desc),
                    warningMessage = permissionWarningMessage.takeIf { permissionWarningKey == "storage" },
                    actionLabel = stringResource(R.string.permission_all_files_action),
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
    warningMessage: String?,
    actionLabel: String,
    testTag: String,
    onClick: () -> Unit,
) {
    val feedback = LocalTapticSoundEngine.current
    val hasWarning = !warningMessage.isNullOrBlank()
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = MaterialTheme.shapes.medium,
        color = MaterialTheme.colorScheme.surfaceContainer,
        border = BorderStroke(
            width = if (hasWarning) 1.5.dp else 1.dp,
            color = if (hasWarning) {
                ObsyncTheme.semantic.warning.copy(alpha = 0.85f)
            } else {
                MaterialTheme.colorScheme.outlineVariant
            },
        ),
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
                    tint = if (hasWarning) ObsyncTheme.semantic.warning else MaterialTheme.colorScheme.primary,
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
            if (hasWarning) {
                Text(
                    text = warningMessage.orEmpty(),
                    style = MaterialTheme.typography.bodySmall,
                    color = ObsyncTheme.semantic.warning,
                    modifier = Modifier.testTag("${testTag}_warning"),
                )
            }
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
    val loadingLabel = stringResource(
        when {
            activeSyncPhase == SyncPhase.PULL -> R.string.repo_loading_pull
            activeSyncPhase == SyncPhase.PUSH -> R.string.repo_loading_push
            activeSyncPhase == SyncPhase.CHECKING || isCheckingRemote -> R.string.repo_loading_checking
            else -> R.string.repo_loading_syncing
        },
    )
    val repoCountersDesc = stringResource(
        R.string.repo_counters_desc,
        localOutgoingCount,
        remoteIncomingCount,
    )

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
                    text = stringResource(R.string.repo_origin, vault.defaultBranch),
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            Spacer(modifier = Modifier.width(12.dp))
            Row(
                modifier = Modifier
                    .semantics(mergeDescendants = true) {
                        contentDescription = repoCountersDesc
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
                        contentDescription = stringResource(R.string.repo_conflicts_detected_icon),
                        tint = ObsyncTheme.semantic.warning,
                        modifier = Modifier.size(18.dp),
                    )
                    Text(
                        text = pluralStringResource(R.plurals.repo_conflict_detected, conflictCount, conflictCount),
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
                    Text(stringResource(R.string.repo_resolve_conflicts, conflictCount))
                }
            }
        }

        if (vault.statusEnum == VaultSyncStatus.ERROR && vault.lastErrorMessage.isNotBlank()) {
            Spacer(modifier = Modifier.height(10.dp))
            InlineFeedbackBanner(
                message = vault.lastErrorMessage,
                tone = FeedbackTone.ERROR,
                iconContentDescription = stringResource(R.string.repo_sync_error_icon),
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
                        text = stringResource(R.string.repo_pulling),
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
                        text = stringResource(R.string.repo_pull),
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
                        text = stringResource(R.string.repo_pushing),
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
                        text = stringResource(R.string.repo_push),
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
                    text = stringResource(if (masterEnabled) R.string.repo_sync_now else R.string.repo_enable_master),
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
    soundEffectsEnabled: Boolean,
    hapticsEnabled: Boolean,
    isBatteryOptimizationIgnored: Boolean = false,
    recentProcessKillCount: Int = 0,
    themeMode: ThemeMode = ThemeMode.DARK,
    onSoundEffectsChange: (Boolean) -> Unit,
    onHapticsChange: (Boolean) -> Unit,
    onToggleBatteryOptimization: (Boolean) -> Unit = {},
    onThemeModeChange: (ThemeMode) -> Unit = {},
) {
    MonochromeCard(
        modifier = Modifier.testTag("card_options"),
    ) {
        Text(
            text = stringResource(R.string.options_title),
            style = MaterialTheme.typography.titleLarge,
        )
        Spacer(modifier = Modifier.height(16.dp))

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = stringResource(R.string.options_battery_reliability_title),
                    style = MaterialTheme.typography.titleMedium,
                )
                Spacer(modifier = Modifier.height(6.dp))
                Text(
                    text = stringResource(R.string.options_battery_reliability_desc),
                    style = MaterialTheme.typography.bodyMedium.copy(lineHeight = 16.5.sp),
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            Spacer(modifier = Modifier.width(12.dp))
            Switch(
                checked = isBatteryOptimizationIgnored,
                onCheckedChange = onToggleBatteryOptimization,
                modifier = Modifier.testTag("battery_reliability_switch"),
            )
        }

        AnimatedVisibility(
            visible = !isBatteryOptimizationIgnored && recentProcessKillCount > 0,
            enter = expandVertically(
                animationSpec = spring(
                    dampingRatio = Spring.DampingRatioNoBouncy,
                    stiffness = Spring.StiffnessMedium,
                ),
            ) + fadeIn(
                animationSpec = spring(
                    dampingRatio = Spring.DampingRatioNoBouncy,
                    stiffness = Spring.StiffnessMedium,
                ),
            ),
            exit = shrinkVertically(
                animationSpec = spring(
                    dampingRatio = Spring.DampingRatioNoBouncy,
                    stiffness = Spring.StiffnessMedium,
                ),
            ) + fadeOut(
                animationSpec = spring(
                    dampingRatio = Spring.DampingRatioNoBouncy,
                    stiffness = Spring.StiffnessMedium,
                ),
            ),
        ) {
            Text(
                text = pluralStringResource(
                    R.plurals.options_battery_kill_hint,
                    recentProcessKillCount,
                    recentProcessKillCount,
                ),
                style = MaterialTheme.typography.bodySmall.copy(lineHeight = 15.sp),
                color = ObsyncTheme.semantic.warning,
                modifier = Modifier
                    .padding(top = 6.dp)
                    .testTag("battery_kill_context_hint"),
            )
        }

        Spacer(modifier = Modifier.height(16.dp))

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = stringResource(R.string.options_sound),
                    style = MaterialTheme.typography.titleMedium,
                )
                Spacer(modifier = Modifier.height(6.dp))
                Text(
                    text = stringResource(R.string.options_sound_desc),
                    style = MaterialTheme.typography.bodyMedium.copy(lineHeight = 16.5.sp),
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

        Spacer(modifier = Modifier.height(16.dp))

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = stringResource(R.string.options_haptics),
                    style = MaterialTheme.typography.titleMedium,
                )
                Spacer(modifier = Modifier.height(6.dp))
                Text(
                    text = stringResource(R.string.options_haptics_desc),
                    style = MaterialTheme.typography.bodyMedium.copy(lineHeight = 16.5.sp),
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

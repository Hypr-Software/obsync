package com.hypr.obsync.ui.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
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
import androidx.compose.material.icons.rounded.AccessibilityNew
import androidx.compose.material.icons.rounded.Bolt
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.FolderOpen
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.rounded.Sync
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.hypr.obsync.R
import com.hypr.obsync.feedback.FeedbackCue
import com.hypr.obsync.feedback.LocalTapticSoundEngine
import com.hypr.obsync.sync.PillToastTone
import com.hypr.obsync.ui.ObsyncUiState
import com.hypr.obsync.ui.theme.ObsyncTheme

@Composable
internal fun WelcomeStepContent(
    uiState: ObsyncUiState,
    onRetryGitCheck: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val feedback = LocalTapticSoundEngine.current
    Column(
        modifier = modifier.fillMaxWidth(),
        horizontalAlignment = Alignment.Start,
        verticalArrangement = Arrangement.spacedBy(28.dp),
    ) {
        Text(
            text = stringResource(R.string.onboarding_welcome_tagline),
            style = MaterialTheme.typography.headlineSmall.copy(
                fontWeight = FontWeight.Normal,
                fontSize = 20.sp,
                lineHeight = 27.sp,
            ),
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.testTag("onboarding_welcome_tagline"),
        )

        Column(
            modifier = Modifier.fillMaxWidth(),
            horizontalAlignment = Alignment.Start,
            verticalArrangement = Arrangement.spacedBy(24.dp),
        ) {
            WelcomeHighlightRow(
                icon = Icons.Rounded.Sync,
                title = stringResource(R.string.welcome_git_title),
                description = stringResource(R.string.welcome_git_desc),
            )
            WelcomeHighlightRow(
                icon = Icons.Rounded.Bolt,
                title = stringResource(R.string.welcome_polling_title),
                description = stringResource(R.string.welcome_polling_desc),
            )
            WelcomeHighlightRow(
                icon = Icons.Rounded.Lock,
                title = stringResource(R.string.welcome_privacy_title),
                description = stringResource(R.string.welcome_privacy_desc),
            )
        }

        if (uiState.systemStatus.hasCheckedSystem && !uiState.systemStatus.gitDiagnostic.isAvailable) {
            val diag = uiState.systemStatus.gitDiagnostic
            val gitErrorMessage = if (diag.errorMessage.isNotBlank()) {
                diag.errorMessage
            } else {
                stringResource(R.string.welcome_git_unavailable_fallback)
            }
            InlineFeedbackBanner(
                title = stringResource(R.string.welcome_git_unavailable_title),
                message = gitErrorMessage,
                tone = FeedbackTone.ERROR,
                iconContentDescription = stringResource(R.string.welcome_git_unavailable_icon),
                shape = MaterialTheme.shapes.large,
                modifier = Modifier.testTag("onboarding_git_binary_error_card"),
                actions = {
                    OutlinedButton(
                        onClick = {
                            feedback?.play(FeedbackCue.ROCKER)
                            onRetryGitCheck()
                        },
                        shape = CircleShape,
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(min = 48.dp)
                            .testTag("onboarding_retry_git_button"),
                    ) {
                        Text(stringResource(R.string.git_retry_check))
                    }
                },
            )
        }
    }
}

@Composable
private fun WelcomeHighlightRow(
    icon: ImageVector,
    title: String,
    description: String,
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.Top,
        horizontalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        Surface(
            shape = CircleShape,
            color = MaterialTheme.colorScheme.surfaceContainerHigh,
            modifier = Modifier.size(48.dp),
        ) {
            Box(contentAlignment = Alignment.Center) {
                Icon(
                    imageVector = icon,
                    contentDescription = null,
                    modifier = Modifier.size(24.dp),
                    tint = MaterialTheme.colorScheme.onSurface,
                )
            }
        }
        Column(
            modifier = Modifier.weight(1f),
            horizontalAlignment = Alignment.Start,
            verticalArrangement = Arrangement.spacedBy(5.dp),
        ) {
            Text(
                text = title,
                style = MaterialTheme.typography.titleLarge,
                color = MaterialTheme.colorScheme.onSurface,
            )
            Text(
                text = description,
                style = MaterialTheme.typography.bodyLarge,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

@Composable
internal fun PermissionsChecklistStepContent(
    uiState: ObsyncUiState,
    onRequestStorageAccess: () -> Unit,
    onRequestAccessibility: () -> Unit,
    onRequestBatteryOptimization: () -> Unit,
    onDismissPermissionFeedback: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val status = uiState.systemStatus

    Column(
        modifier = modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(18.dp),
    ) {
        if (uiState.permissionsErrorMessage.isNotBlank()) {
            InlineFeedbackBanner(
                message = uiState.permissionsErrorMessage,
                tone = FeedbackTone.ERROR,
                iconContentDescription = stringResource(R.string.permission_launch_error),
                onDismiss = onDismissPermissionFeedback,
                modifier = Modifier.testTag("onboarding_permission_error_banner"),
            )
        }

        val storageWarning = uiState.permissionWarningMessage.takeIf {
            !status.hasAllFilesAccess && uiState.permissionWarningKey == "storage"
        }
        val accessibilityWarning = uiState.permissionWarningMessage.takeIf {
            !status.isAccessibilityEnabled && uiState.permissionWarningKey == "accessibility"
        }

        PermissionChecklistCard(
            icon = Icons.Rounded.FolderOpen,
            title = stringResource(R.string.permission_all_files_title),
            badgeText = stringResource(if (status.hasAllFilesAccess) R.string.common_granted else R.string.common_required),
            badgeTone = if (status.hasAllFilesAccess) PillToastTone.SUCCESS else PillToastTone.WARNING,
            isGranted = status.hasAllFilesAccess,
            description = stringResource(R.string.permission_all_files_desc),
            warningMessage = storageWarning,
            actionLabel = stringResource(R.string.permission_all_files_action),
            testTag = "onboarding_grant_storage_button",
            onActionClick = onRequestStorageAccess,
        )

        PermissionChecklistCard(
            icon = Icons.Rounded.AccessibilityNew,
            title = stringResource(R.string.permission_focus_title),
            badgeText = stringResource(if (status.isAccessibilityEnabled) R.string.common_granted else R.string.common_required),
            badgeTone = if (status.isAccessibilityEnabled) PillToastTone.SUCCESS else PillToastTone.WARNING,
            isGranted = status.isAccessibilityEnabled,
            description = stringResource(R.string.permission_focus_desc),
            warningMessage = accessibilityWarning,
            actionLabel = stringResource(R.string.permission_focus_action),
            testTag = "onboarding_grant_accessibility_button",
            onActionClick = onRequestAccessibility,
        )
    }
}

@Composable
private fun PermissionChecklistCard(
    icon: ImageVector,
    title: String,
    badgeText: String,
    badgeTone: PillToastTone,
    isGranted: Boolean,
    description: String,
    warningMessage: String?,
    actionLabel: String,
    testTag: String,
    onActionClick: () -> Unit,
) {
    val feedback = LocalTapticSoundEngine.current
    val hasWarning = !isGranted && !warningMessage.isNullOrBlank()
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = MaterialTheme.shapes.large,
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        border = BorderStroke(
            width = if (hasWarning || isGranted) 2.dp else 1.5.dp,
            color = when {
                isGranted -> ObsyncTheme.semantic.success.copy(alpha = 0.55f)
                hasWarning -> ObsyncTheme.semantic.warning.copy(alpha = 0.85f)
                else -> MaterialTheme.colorScheme.outlineVariant
            },
        ),
    ) {
        Column(
            modifier = Modifier.padding(18.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Row(
                    modifier = Modifier.weight(1f),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Icon(
                        imageVector = icon,
                        contentDescription = null,
                        modifier = Modifier.size(20.dp),
                        tint = when {
                            isGranted -> ObsyncTheme.semantic.success
                            hasWarning -> ObsyncTheme.semantic.warning
                            else -> MaterialTheme.colorScheme.onSurface
                        },
                    )
                    Text(
                        text = title,
                        style = MaterialTheme.typography.titleMedium,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                Spacer(modifier = Modifier.width(8.dp))
                if (isGranted) {
                    Icon(
                        imageVector = Icons.Rounded.CheckCircle,
                        contentDescription = stringResource(R.string.common_granted),
                        modifier = Modifier.size(22.dp),
                        tint = ObsyncTheme.semantic.success,
                    )
                } else {
                    SemanticStatePill(
                        label = badgeText,
                        tone = badgeTone,
                    )
                }
            }

            Text(
                text = description,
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

            if (!isGranted) {
                OutlinedButton(
                    onClick = {
                        feedback?.play(FeedbackCue.ROCKER)
                        onActionClick()
                    },
                    shape = CircleShape,
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 52.dp)
                        .testTag(testTag),
                ) {
                    Text(actionLabel)
                }
            }
        }
    }
}

@Composable
internal fun LocationAndCloneStepContent(
    uiState: ObsyncUiState,
    onRetryGitCheck: () -> Unit,
    onSelectFolder: () -> Unit,
    onSignInWithGitHub: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val draft = uiState.cloneDraft
    val repo = draft.selectedRepo
    val status = uiState.systemStatus
    val feedback = LocalTapticSoundEngine.current

    Column(
        modifier = modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        Surface(
            modifier = Modifier
                .fillMaxWidth()
                .testTag("onboarding_clone_summary_card"),
            shape = MaterialTheme.shapes.large,
            color = MaterialTheme.colorScheme.surfaceContainer,
            border = BorderStroke(1.5.dp, MaterialTheme.colorScheme.outlineVariant),
        ) {
            Column(
                modifier = Modifier.padding(18.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                val summaryMain = stringResource(R.string.onboarding_summary_main)
                val summaryPath = if (draft.effectiveTargetPath.isNotBlank()) {
                    draft.effectiveTargetPath
                } else {
                    stringResource(R.string.onboarding_summary_tap_folder)
                }
                Text(
                    text = stringResource(R.string.onboarding_location_summary_title),
                    style = MaterialTheme.typography.titleMedium,
                )
                SummaryLine(
                    label = stringResource(R.string.onboarding_summary_repository),
                    value = repo?.fullName ?: stringResource(R.string.onboarding_summary_not_selected),
                )
                SummaryLine(
                    label = stringResource(R.string.onboarding_summary_branch),
                    value = repo?.defaultBranch?.takeIf { it.isNotBlank() } ?: summaryMain,
                )
                SummaryLine(
                    label = stringResource(R.string.onboarding_summary_path),
                    value = summaryPath,
                )
                if (draft.selectedFolderPath.isNotBlank() && repo != null) {
                    Text(
                        text = stringResource(R.string.onboarding_subfolder_hint, repo.name),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        }

        if (status.hasCheckedSystem && !status.gitDiagnostic.isAvailable) {
            val gitErrorMessage = if (status.gitDiagnostic.errorMessage.isNotBlank()) {
                status.gitDiagnostic.errorMessage
            } else {
                stringResource(R.string.onboarding_git_unavailable)
            }
            InlineFeedbackBanner(
                message = gitErrorMessage,
                tone = FeedbackTone.ERROR,
                iconContentDescription = stringResource(R.string.welcome_git_unavailable_icon),
                modifier = Modifier.testTag("onboarding_clone_git_error_card"),
                actions = {
                    OutlinedButton(
                        onClick = {
                            feedback?.play(FeedbackCue.ROCKER)
                            onRetryGitCheck()
                        },
                        shape = CircleShape,
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(min = 48.dp)
                            .testTag("onboarding_clone_retry_git_button"),
                    ) {
                        Text(stringResource(R.string.git_retry_check))
                    }
                },
            )
        }

        if (draft.errorMessage.isNotBlank()) {
            val isAuthIssue = draft.isAuthError

            InlineFeedbackBanner(
                message = draft.errorMessage,
                tone = FeedbackTone.ERROR,
                iconContentDescription = stringResource(R.string.onboarding_clone_error_icon),
                modifier = Modifier.testTag("onboarding_clone_error_banner"),
                actions = if (!draft.isCloning && !draft.cloneSucceeded) {
                    {
                        OutlinedButton(
                            onClick = {
                                feedback?.play(FeedbackCue.ROCKER)
                                onSelectFolder()
                            },
                            shape = CircleShape,
                            modifier = Modifier
                                .weight(1f)
                                .heightIn(min = 48.dp)
                                .testTag("onboarding_clone_change_folder_button"),
                        ) {
                            Text(stringResource(R.string.onboarding_choose_another))
                        }
                        if (isAuthIssue) {
                            Button(
                                onClick = {
                                    feedback?.play(FeedbackCue.ROCKER)
                                    onSignInWithGitHub()
                                },
                                shape = CircleShape,
                                modifier = Modifier
                                    .weight(1f)
                                    .heightIn(min = 48.dp)
                                    .testTag("onboarding_clone_refresh_auth_button"),
                            ) {
                                Text(stringResource(R.string.repo_refresh_auth))
                            }
                        }
                    }
                } else {
                    null
                },
            )
        }
    }
}

@Composable
private fun SummaryLine(
    label: String,
    value: String,
) {
    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Text(
            text = value,
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.onSurface,
        )
    }
}

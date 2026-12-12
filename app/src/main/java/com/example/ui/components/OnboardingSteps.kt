package com.example.ui.components

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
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
import androidx.compose.material.icons.rounded.BatteryChargingFull
import androidx.compose.material.icons.rounded.Bolt
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.FolderOpen
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.rounded.Sync
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.R
import com.example.feedback.FeedbackCue
import com.example.feedback.LocalTapticSoundEngine
import com.example.sync.PillToastTone
import com.example.ui.ObsyncUiState
import com.example.ui.theme.ObsyncTheme
import kotlin.math.roundToInt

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
                title = "Native Git over GitHub",
                description = "Pull, commit, and push plain Markdown files directly into your vault folder.",
            )
            WelcomeHighlightRow(
                icon = Icons.Rounded.Bolt,
                title = "Zero Background Polling",
                description = "Syncs only when you open or leave Obsidian so your battery stays untouched.",
            )
            WelcomeHighlightRow(
                icon = Icons.Rounded.Lock,
                title = "Private by Design",
                description = "Your notes live in your own GitHub repository with no third-party cloud lock-in.",
            )
        }

        if (uiState.systemStatus.hasCheckedSystem && !uiState.systemStatus.gitDiagnostic.isAvailable) {
            val diag = uiState.systemStatus.gitDiagnostic
            InlineFeedbackBanner(
                title = "Native Git Engine Unavailable",
                message = diag.errorMessage.ifBlank { "Unable to verify bundled Git binary on this device." },
                tone = FeedbackTone.ERROR,
                iconContentDescription = "Native Git unavailable",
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
                        Text("Retry Git Check")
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
                iconContentDescription = "Permission launch error",
                onDismiss = onDismissPermissionFeedback,
                modifier = Modifier.testTag("onboarding_permission_error_banner"),
            )
        }

        if (uiState.permissionWarningMessage.isNotBlank()) {
            InlineFeedbackBanner(
                message = uiState.permissionWarningMessage,
                tone = FeedbackTone.WARNING,
                iconContentDescription = "Permission pending warning",
                onDismiss = onDismissPermissionFeedback,
                modifier = Modifier.testTag("onboarding_permission_warning_banner"),
            )
        }

        PermissionChecklistCard(
            icon = Icons.Rounded.FolderOpen,
            title = "All Files Access",
            badgeText = if (status.hasAllFilesAccess) "Granted" else "Required",
            badgeTone = if (status.hasAllFilesAccess) PillToastTone.SUCCESS else PillToastTone.WARNING,
            isGranted = status.hasAllFilesAccess,
            description = "Allows native Git to read and write plain Markdown files inside your shared Obsidian vault folder.",
            actionLabel = "Grant All Files Access",
            testTag = "onboarding_grant_storage_button",
            onActionClick = onRequestStorageAccess,
        )

        PermissionChecklistCard(
            icon = Icons.Rounded.AccessibilityNew,
            title = "Obsidian Focus Detection",
            badgeText = if (status.isAccessibilityEnabled) "Granted" else "Auto-Sync",
            badgeTone = if (status.isAccessibilityEnabled) PillToastTone.SUCCESS else PillToastTone.NEUTRAL,
            isGranted = status.isAccessibilityEnabled,
            description = "Accessibility service that detects only when you open or leave Obsidian for instant sync without background polling. Obsync never reads screen text or keystrokes.",
            actionLabel = "Enable Focus Detection",
            testTag = "onboarding_grant_accessibility_button",
            onActionClick = onRequestAccessibility,
        )

        PermissionChecklistCard(
            icon = Icons.Rounded.BatteryChargingFull,
            title = "Unrestricted Battery",
            badgeText = if (status.isBatteryOptimizationIgnored) "Granted" else "Auto-Sync",
            badgeTone = if (status.isBatteryOptimizationIgnored) PillToastTone.SUCCESS else PillToastTone.NEUTRAL,
            isGranted = status.isBatteryOptimizationIgnored,
            description = "Prevents Android from pausing background pushes right after you close Obsidian.",
            actionLabel = "Disable Battery Optimization",
            testTag = "onboarding_grant_battery_button",
            onActionClick = onRequestBatteryOptimization,
        )

        if (status.hasAllFilesAccess && !status.allRequiredPermissionsGranted) {
            Text(
                text = "Storage access is ready. You can finish Auto-Sync permissions now or anytime later from the main screen.",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(horizontal = 4.dp),
            )
        }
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
    actionLabel: String,
    testTag: String,
    onActionClick: () -> Unit,
) {
    val feedback = LocalTapticSoundEngine.current
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = MaterialTheme.shapes.large,
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        border = BorderStroke(
            width = 2.dp,
            color = if (isGranted) {
                ObsyncTheme.semantic.success.copy(alpha = 0.55f)
            } else {
                MaterialTheme.colorScheme.outlineVariant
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
                        tint = if (isGranted) {
                            ObsyncTheme.semantic.success
                        } else {
                            MaterialTheme.colorScheme.onSurface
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
                        contentDescription = "Granted",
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
    onReauthenticateGitHub: () -> Unit,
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
                Text(
                    text = "Vault Installation Summary",
                    style = MaterialTheme.typography.titleMedium,
                )
                SummaryLine(
                    label = "Repository",
                    value = repo?.fullName ?: "Not selected",
                )
                SummaryLine(
                    label = "Branch",
                    value = repo?.defaultBranch?.ifBlank { "main" } ?: "main",
                )
                SummaryLine(
                    label = "Device Path",
                    value = draft.effectiveTargetPath.ifBlank {
                        "Tap Select Folder below to choose where your vault folder will be created"
                    },
                )
                if (draft.selectedFolderPath.isNotBlank() && repo != null) {
                    Text(
                        text = "Obsync always creates a dedicated '${repo.name}' subfolder so plain system folders stay clean.",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        }

        if (status.hasCheckedSystem && !status.gitDiagnostic.isAvailable) {
            InlineFeedbackBanner(
                message = status.gitDiagnostic.errorMessage.ifBlank {
                    "Native Git binary is unavailable on this device."
                },
                tone = FeedbackTone.ERROR,
                iconContentDescription = "Native Git unavailable",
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
                        Text("Retry Git Check")
                    }
                },
            )
        }

        if (draft.isCloning || draft.cloneSucceeded) {
            Surface(
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("onboarding_clone_progress_card"),
                shape = MaterialTheme.shapes.large,
                color = MaterialTheme.colorScheme.surfaceContainerHigh,
                border = BorderStroke(1.5.dp, MaterialTheme.colorScheme.outlineVariant),
            ) {
                Column(
                    modifier = Modifier.padding(18.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    val targetFraction = draft.cloneProgressFraction
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            text = draft.cloneProgressText.ifBlank {
                                "Installing ${repo?.name ?: "vault"} into device storage..."
                            },
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurface,
                            modifier = Modifier
                                .weight(1f)
                                .testTag("onboarding_clone_progress_text"),
                        )
                        if (targetFraction != null) {
                            Spacer(modifier = Modifier.width(8.dp))
                            Text(
                                text = "${(targetFraction * 100f).roundToInt().coerceIn(0, 100)}%",
                                style = MaterialTheme.typography.labelMedium,
                                color = MaterialTheme.colorScheme.primary,
                            )
                        }
                    }

                    if (targetFraction != null) {
                        val animatedProgress by animateFloatAsState(
                            targetValue = targetFraction.coerceIn(0f, 1f),
                            animationSpec = tween(durationMillis = 180),
                            label = "git_clone_progress",
                        )
                        LinearProgressIndicator(
                            progress = { animatedProgress },
                            strokeCap = StrokeCap.Round,
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(6.dp)
                                .testTag("onboarding_clone_progress_bar"),
                        )
                    } else {
                        LinearProgressIndicator(
                            strokeCap = StrokeCap.Round,
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(6.dp)
                                .testTag("onboarding_clone_progress_bar"),
                        )
                    }
                }
            }
        }

        if (draft.errorMessage.isNotBlank()) {
            val isAuthIssue = draft.errorMessage.contains("Authentication", ignoreCase = true) ||
                draft.errorMessage.contains("401", ignoreCase = true) ||
                draft.errorMessage.contains("403", ignoreCase = true) ||
                draft.errorMessage.contains("credential", ignoreCase = true) ||
                draft.errorMessage.contains("expired", ignoreCase = true)

            InlineFeedbackBanner(
                message = draft.errorMessage,
                tone = FeedbackTone.ERROR,
                iconContentDescription = "Clone error",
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
                            Text("Choose Another Folder")
                        }
                        if (isAuthIssue) {
                            Button(
                                onClick = {
                                    feedback?.play(FeedbackCue.ROCKER)
                                    onReauthenticateGitHub()
                                },
                                shape = CircleShape,
                                modifier = Modifier
                                    .weight(1f)
                                    .heightIn(min = 48.dp)
                                    .testTag("onboarding_clone_refresh_auth_button"),
                            ) {
                                Text("Refresh Auth")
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

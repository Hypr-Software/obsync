package com.example.ui.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.ErrorOutline
import androidx.compose.material.icons.rounded.FolderOpen
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.rounded.OpenInBrowser
import androidx.compose.material.icons.rounded.Public
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.VerifiedUser
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.data.github.GitHubRepoDto
import com.example.feedback.FeedbackCue
import com.example.feedback.LocalTapticSoundEngine
import com.example.ui.RepoValidationState
import com.example.ui.theme.ObsyncTheme

@Composable
internal fun AuthorizedRepoCard(
    repo: GitHubRepoDto,
    selected: Boolean,
    onClick: () -> Unit,
) {
    val feedback = LocalTapticSoundEngine.current
    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .clip(MaterialTheme.shapes.medium)
            .clickable {
                feedback?.play(FeedbackCue.ROCKER)
                onClick()
            }
            .testTag("github_repo_card_${repo.name}"),
        shape = MaterialTheme.shapes.medium,
        color = if (selected) {
            MaterialTheme.colorScheme.surfaceContainerHigh
        } else {
            MaterialTheme.colorScheme.surfaceContainer
        },
        border = BorderStroke(
            width = if (selected) 1.5.dp else 1.dp,
            color = if (selected) {
                MaterialTheme.colorScheme.primary
            } else {
                MaterialTheme.colorScheme.outlineVariant
            },
        ),
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 14.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Icon(
                imageVector = if (repo.isPrivate) Icons.Rounded.Lock else Icons.Rounded.Public,
                contentDescription = if (repo.isPrivate) "Private" else "Public",
                modifier = Modifier.size(18.dp),
            )
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = repo.fullName,
                    style = MaterialTheme.typography.titleMedium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    text = "Default branch: ${repo.defaultBranch}",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            if (selected) {
                Icon(
                    imageVector = Icons.Rounded.CheckCircle,
                    contentDescription = "Selected repository",
                    tint = MaterialTheme.colorScheme.primary,
                )
            } else {
                Icon(
                    imageVector = Icons.Rounded.FolderOpen,
                    contentDescription = "Select repository",
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}

@Composable
internal fun GitHubInstallationPromptCard(
    onOpenGitHubSelector: () -> Unit,
    onRefreshRepos: () -> Unit,
) {
    val feedback = LocalTapticSoundEngine.current
    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .testTag("github_install_prompt_card"),
        shape = MaterialTheme.shapes.large,
        color = MaterialTheme.colorScheme.surfaceContainer,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
    ) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text(
                text = "Select Your Vault Repository",
                style = MaterialTheme.typography.titleMedium,
            )
            Text(
                text = "Choose which repository Obsync is allowed to sync on GitHub.",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )

            Button(
                onClick = {
                    feedback?.play(FeedbackCue.ROCKER)
                    onOpenGitHubSelector()
                },
                shape = CircleShape,
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 50.dp)
                    .testTag("open_github_repo_installer_button"),
            ) {
                Icon(Icons.Rounded.OpenInBrowser, contentDescription = null, modifier = Modifier.size(18.dp))
                Spacer(modifier = Modifier.width(8.dp))
                Text("Select Repository on GitHub")
            }

            OutlinedButton(
                onClick = {
                    feedback?.play(FeedbackCue.ROCKER)
                    onRefreshRepos()
                },
                shape = CircleShape,
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 48.dp)
                    .testTag("refresh_after_github_install_button"),
            ) {
                Icon(Icons.Rounded.Refresh, contentDescription = null, modifier = Modifier.size(18.dp))
                Spacer(modifier = Modifier.width(8.dp))
                Text("Refresh")
            }
        }
    }
}

@Composable
internal fun RepoValidationCard(
    selectedRepo: GitHubRepoDto,
    validation: RepoValidationState,
    onRetryValidation: () -> Unit,
    onReauthenticate: () -> Unit,
    onConfirmValidatedRepo: () -> Unit,
    showConfirmButton: Boolean = true,
    onOpenGitHubRepoPicker: (() -> Unit)? = null,
) {
    if (validation is RepoValidationState.Valid &&
        validation.canPush &&
        !validation.isEmptyRepo &&
        !showConfirmButton
    ) {
        return
    }

    val feedback = LocalTapticSoundEngine.current

    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .testTag("repo_validation_card"),
        shape = MaterialTheme.shapes.medium,
        color = MaterialTheme.colorScheme.surfaceContainer,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
    ) {
        Column(
            modifier = Modifier.padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            when (validation) {
                is RepoValidationState.Validating -> {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(18.dp),
                            strokeWidth = 2.dp,
                        )
                        Text(
                            text = "Verifying GitHub-granted permissions for ${selectedRepo.fullName}...",
                            style = MaterialTheme.typography.bodyMedium,
                        )
                    }
                }

                is RepoValidationState.Valid -> {
                    if (!validation.canPush) {
                        Text(
                            text = "This repository currently has read-only access. Update permissions on GitHub if you want Obsync to push edits.",
                            style = MaterialTheme.typography.bodyMedium,
                            color = ObsyncTheme.semantic.warning,
                        )
                    } else if (validation.isEmptyRepo) {
                        Text(
                            text = "Repository is currently empty and ready for initial push.",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    if (showConfirmButton) {
                        Button(
                            onClick = {
                                feedback?.play(FeedbackCue.ROCKER)
                                onConfirmValidatedRepo()
                            },
                            shape = CircleShape,
                            modifier = Modifier
                                .fillMaxWidth()
                                .heightIn(min = 48.dp)
                                .testTag("confirm_validated_repo_button"),
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.VerifiedUser,
                                contentDescription = null,
                                modifier = Modifier.size(18.dp),
                            )
                            Spacer(modifier = Modifier.width(8.dp))
                            Text("Use ${validation.repo.name}")
                        }
                    }
                }

                is RepoValidationState.Invalid -> {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.ErrorOutline,
                            contentDescription = "Validation failed",
                            tint = ObsyncTheme.semantic.error,
                            modifier = Modifier.size(18.dp),
                        )
                        Text(
                            text = validation.message,
                            style = MaterialTheme.typography.bodyMedium,
                            color = ObsyncTheme.semantic.error,
                        )
                    }
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        OutlinedButton(
                            onClick = {
                                feedback?.play(FeedbackCue.ROCKER)
                                onRetryValidation()
                            },
                            shape = CircleShape,
                            modifier = Modifier
                                .weight(1f)
                                .heightIn(min = 48.dp)
                                .testTag("retry_repo_validation_button"),
                        ) {
                            Text("Retry")
                        }
                        val needsAuthRefresh = validation.message.contains("401", ignoreCase = true) ||
                            validation.message.contains("expired", ignoreCase = true)
                        val needsGitHubAccess = onOpenGitHubRepoPicker != null && (
                            validation.message.contains("403", ignoreCase = true) ||
                                validation.message.contains("404", ignoreCase = true) ||
                                validation.message.contains("not granted", ignoreCase = true) ||
                                validation.message.contains("access", ignoreCase = true)
                            )
                        if (needsAuthRefresh) {
                            Button(
                                onClick = {
                                    feedback?.play(FeedbackCue.ROCKER)
                                    onReauthenticate()
                                },
                                shape = CircleShape,
                                modifier = Modifier
                                    .weight(1f)
                                    .heightIn(min = 48.dp)
                                    .testTag("reauth_from_validation_button"),
                            ) {
                                Text("Refresh Auth")
                            }
                        } else if (needsGitHubAccess && onOpenGitHubRepoPicker != null) {
                            Button(
                                onClick = {
                                    feedback?.play(FeedbackCue.ROCKER)
                                    onOpenGitHubRepoPicker()
                                },
                                shape = CircleShape,
                                modifier = Modifier
                                    .weight(1f)
                                    .heightIn(min = 48.dp)
                                    .testTag("github_access_from_validation_button"),
                            ) {
                                Text("GitHub Access")
                            }
                        }
                    }
                }

                RepoValidationState.Idle -> {
                    OutlinedButton(
                        onClick = {
                            feedback?.play(FeedbackCue.ROCKER)
                            onRetryValidation()
                        },
                        shape = CircleShape,
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(min = 48.dp)
                            .testTag("validate_repo_button"),
                    ) {
                        Text("Verify ${selectedRepo.name}")
                    }
                }
            }
        }
    }
}

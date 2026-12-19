package com.hypr.obsync.ui.components

import androidx.compose.animation.AnimatedVisibility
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
import androidx.compose.material.icons.automirrored.rounded.Logout
import androidx.compose.material.icons.rounded.ErrorOutline
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.hypr.obsync.R
import com.hypr.obsync.config.DistributionConfig
import com.hypr.obsync.data.github.GitHubRepoDto
import com.hypr.obsync.data.prefs.AuthMethod
import com.hypr.obsync.feedback.FeedbackCue
import com.hypr.obsync.feedback.LocalTapticSoundEngine
import com.hypr.obsync.sync.PillToastTone
import com.hypr.obsync.ui.ObsyncUiState

@Composable
internal fun ConnectGitHubStepContent(
    uiState: ObsyncUiState,
    showPatInput: Boolean,
    patToken: String,
    onPatTokenChange: (String) -> Unit,
    onSignInWithGitHub: () -> Unit,
    onSignInWithPat: (String) -> Unit,
    onSignOut: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val settings = uiState.settings
    val authState = uiState.githubAuth
    val isConnected = settings.isSignedIn && uiState.isGitHubAuthValid
    val isExpiredSession = settings.isSignedIn && !uiState.isGitHubAuthValid
    val feedback = LocalTapticSoundEngine.current

    Column(
        modifier = modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        if (isConnected) {
            Surface(
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("onboarding_github_connected_card"),
                shape = MaterialTheme.shapes.large,
                color = MaterialTheme.colorScheme.surfaceContainerLow,
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
            ) {
                Column(
                    modifier = Modifier.padding(18.dp),
                    verticalArrangement = Arrangement.spacedBy(14.dp),
                ) {
                    GitHubAccountHeaderRow(
                        avatarUrl = settings.githubAvatarUrl,
                        displayName = settings.githubDisplayName,
                        username = settings.githubUsername,
                        subtitle = "@${settings.githubUsername} · ${
                            if (settings.authMethod == AuthMethod.PAT) stringResource(R.string.auth_method_pat) else stringResource(R.string.auth_method_oauth)
                        }",
                        avatarSize = 44.dp,
                        trailingContent = {
                            SemanticStatePill(
                                label = stringResource(
                                    if (settings.authMethod == AuthMethod.PAT) R.string.auth_method_pat else R.string.auth_method_oauth,
                                ),
                                tone = PillToastTone.SUCCESS,
                            )
                        },
                    )

                    OutlinedButton(
                        onClick = onSignOut,
                        shape = CircleShape,
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(min = 48.dp)
                            .testTag("onboarding_switch_github_button"),
                    ) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Rounded.Logout,
                            contentDescription = null,
                            modifier = Modifier.size(18.dp),
                        )
                        Spacer(modifier = Modifier.width(8.dp))
                        Text(stringResource(R.string.onboarding_switch_account))
                    }
                }
            }
        } else {
            if (isExpiredSession) {
                GitHubExpiredSessionBanner(
                    username = settings.githubUsername,
                    messageSuffix = stringResource(R.string.auth_session_expired_short_suffix),
                )
            }

            val oauthEnabled = DistributionConfig.isOAuthEnabled
            val patVisible = showPatInput || !oauthEnabled

            if (!patVisible) {
                Surface(
                    modifier = Modifier.fillMaxWidth(),
                    shape = MaterialTheme.shapes.large,
                    color = MaterialTheme.colorScheme.surfaceContainerLow,
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                ) {
                    Column(
                        modifier = Modifier.padding(18.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Text(
                            text = stringResource(R.string.signin_title_account),
                            style = MaterialTheme.typography.titleMedium,
                        )
                        Text(
                            text = stringResource(R.string.onboarding_github_account_subtitle),
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            }

            AnimatedVisibility(visible = patVisible) {
                Surface(
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("onboarding_pat_card"),
                    shape = MaterialTheme.shapes.large,
                    color = MaterialTheme.colorScheme.surfaceContainerLow,
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                ) {
                    Column(
                        modifier = Modifier.padding(18.dp),
                        verticalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        Text(
                            text = stringResource(if (oauthEnabled) R.string.onboarding_pat_title else R.string.github_pat_only_title),
                            style = MaterialTheme.typography.titleMedium,
                        )
                        Text(
                            text = stringResource(if (oauthEnabled) R.string.onboarding_pat_desc else R.string.github_pat_only_desc),
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )

                        GitHubPatFormFields(
                            patToken = patToken,
                            onPatTokenChange = onPatTokenChange,
                            patErrorMessage = uiState.patErrorMessage,
                            isValidatingPat = uiState.isValidatingPat,
                            onConnectWithPat = { onSignInWithPat(patToken) },
                            inputTestTag = "onboarding_pat_token_input",
                            errorTestTag = "onboarding_pat_error_banner",
                            buttonTestTag = "onboarding_pat_connect_button",
                            useFilledButton = true,
                            connectLabel = stringResource(R.string.onboarding_pat_connect),
                            retryLabel = stringResource(R.string.onboarding_pat_retry),
                        )
                    }
                }
            }

            if (authState.noticeMessage.isNotBlank()) {
                InlineFeedbackBanner(
                    message = authState.noticeMessage,
                    tone = FeedbackTone.WARNING,
                    icon = Icons.Rounded.ErrorOutline,
                    iconContentDescription = stringResource(R.string.signin_notice_icon),
                    showBorder = false,
                    modifier = Modifier.testTag("onboarding_auth_notice_banner"),
                )
            }

            if (authState.errorMessage.isNotBlank()) {
                InlineFeedbackBanner(
                    message = authState.errorMessage,
                    tone = FeedbackTone.ERROR,
                    iconContentDescription = stringResource(R.string.auth_error_icon),
                    showBorder = true,
                    modifier = Modifier.testTag("onboarding_auth_error_banner"),
                    actions = {
                        if (DistributionConfig.isOAuthEnabled) {
                            OutlinedButton(
                                onClick = {
                                    if (!authState.isBusy) {
                                        feedback?.play(FeedbackCue.ROCKER)
                                        onSignInWithGitHub()
                                    }
                                },
                                enabled = !authState.isBusy,
                                shape = CircleShape,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .heightIn(min = 48.dp)
                                    .testTag("onboarding_retry_auth_button"),
                            ) {
                                Text(stringResource(R.string.onboarding_try_again))
                            }
                        }
                    },
                )
            }
        }
    }
}

@Composable
internal fun SelectRepoStepContent(
    uiState: ObsyncUiState,
    onSearchQueryChange: (String) -> Unit,
    onSelectRepo: (GitHubRepoDto) -> Unit,
    onRetryRepoValidation: (GitHubRepoDto) -> Unit,
    onSignInWithGitHub: () -> Unit,
    onRefreshRepos: () -> Unit,
    onOpenGitHubRepoPicker: () -> Unit,
    onSignOut: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val settings = uiState.settings
    val feedback = LocalTapticSoundEngine.current
    val filteredRepos = remember(uiState.repositories, uiState.repoSearchQuery) {
        if (uiState.repoSearchQuery.isBlank()) {
            uiState.repositories
        } else {
            uiState.repositories.filter {
                it.fullName.contains(uiState.repoSearchQuery, ignoreCase = true) ||
                    (it.description?.contains(uiState.repoSearchQuery, ignoreCase = true) == true)
            }
        }
    }

    Column(
        modifier = modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Surface(
            modifier = Modifier.fillMaxWidth(),
            shape = MaterialTheme.shapes.medium,
            color = MaterialTheme.colorScheme.surfaceContainerLow,
            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
        ) {
            GitHubAccountHeaderRow(
                avatarUrl = settings.githubAvatarUrl,
                displayName = settings.githubDisplayName,
                username = settings.githubUsername,
                subtitle = "@${settings.githubUsername}",
                avatarSize = 34.dp,
                modifier = Modifier.padding(horizontal = 14.dp, vertical = 12.dp),
            )
        }

        if (uiState.repoErrorMessage.isNotBlank()) {
            InlineFeedbackBanner(
                message = uiState.repoErrorMessage,
                tone = FeedbackTone.ERROR,
                iconContentDescription = stringResource(R.string.onboarding_repo_error_icon),
                modifier = Modifier.testTag("onboarding_repo_error_banner"),
                actions = {
                    OutlinedButton(
                        onClick = {
                            feedback?.play(FeedbackCue.ROCKER)
                            onRefreshRepos()
                        },
                        enabled = !uiState.isLoadingRepos,
                        shape = CircleShape,
                        modifier = Modifier
                            .weight(1f)
                            .heightIn(min = 48.dp)
                            .testTag("onboarding_retry_repos_button"),
                    ) {
                        Text(stringResource(R.string.common_retry))
                    }
                    if (uiState.repoErrorRequiresAuth) {
                        Button(
                            onClick = {
                                feedback?.play(FeedbackCue.ROCKER)
                                onSignInWithGitHub()
                            },
                            shape = CircleShape,
                            modifier = Modifier
                                .weight(1f)
                                .heightIn(min = 48.dp)
                                .testTag("onboarding_reauth_from_repo_error_button"),
                        ) {
                            Text(stringResource(R.string.repo_refresh_auth))
                        }
                    }
                },
            )
        }

        if (uiState.isLoadingRepos) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(140.dp),
                contentAlignment = Alignment.Center,
            ) {
                CircularProgressIndicator(strokeWidth = 2.dp)
            }
        } else if (uiState.installationState.needsGitHubInstallation) {
            Surface(
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("onboarding_github_install_info_card"),
                shape = MaterialTheme.shapes.large,
                color = MaterialTheme.colorScheme.surfaceContainerLow,
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
            ) {
                Column(
                    modifier = Modifier.padding(18.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Text(
                        text = stringResource(R.string.onboarding_authorize_title),
                        style = MaterialTheme.typography.titleMedium,
                    )
                    Text(
                        text = stringResource(R.string.onboarding_authorize_desc),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    OutlinedButton(
                        onClick = {
                            feedback?.play(FeedbackCue.ROCKER)
                            onRefreshRepos()
                        },
                        shape = CircleShape,
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(min = 48.dp)
                            .testTag("onboarding_refresh_install_repos_button"),
                    ) {
                        Text(stringResource(R.string.onboarding_refresh_authorized))
                    }
                }
            }
        } else if (uiState.installationState.isOAuthAppMisconfigured) {
            Surface(
                modifier = Modifier.fillMaxWidth(),
                shape = MaterialTheme.shapes.large,
                color = MaterialTheme.colorScheme.surfaceContainerLow,
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
            ) {
                Column(
                    modifier = Modifier.padding(18.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    Text(
                        text = stringResource(R.string.onboarding_misconfigured_desc),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    OutlinedButton(
                        onClick = {
                            feedback?.play(FeedbackCue.UNDO)
                            onSignOut()
                        },
                        shape = CircleShape,
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(min = 48.dp)
                            .testTag("onboarding_misconfigured_switch_account_button"),
                    ) {
                        Text(stringResource(R.string.onboarding_switch_token))
                    }
                }
            }
        } else if (uiState.repositories.isEmpty() && uiState.repoErrorMessage.isBlank()) {
            Surface(
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("onboarding_empty_repos_card"),
                shape = MaterialTheme.shapes.large,
                color = MaterialTheme.colorScheme.surfaceContainerLow,
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
            ) {
                Column(
                    modifier = Modifier.padding(18.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Text(
                        text = stringResource(R.string.onboarding_no_repos_title),
                        style = MaterialTheme.typography.titleMedium,
                    )
                    Text(
                        text = stringResource(R.string.onboarding_no_repos_desc),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        OutlinedButton(
                            onClick = {
                                feedback?.play(FeedbackCue.ROCKER)
                                onRefreshRepos()
                            },
                            shape = CircleShape,
                            modifier = Modifier
                                .weight(1f)
                                .heightIn(min = 48.dp)
                                .testTag("onboarding_empty_repos_refresh_button"),
                        ) {
                            Text(stringResource(R.string.common_refresh))
                        }
                        OutlinedButton(
                            onClick = {
                                feedback?.play(FeedbackCue.UNDO)
                                onSignOut()
                            },
                            shape = CircleShape,
                            modifier = Modifier
                                .weight(1f)
                                .heightIn(min = 48.dp)
                                .testTag("onboarding_empty_repos_switch_button"),
                        ) {
                            Text(stringResource(R.string.onboarding_switch_account))
                        }
                    }
                }
            }
        } else {
            if (uiState.repositories.size == 1 &&
                uiState.installationState.repositorySelection.equals("all", ignoreCase = true)
            ) {
                InlineFeedbackBanner(
                    message = stringResource(R.string.sheet_all_repos_warning),
                    tone = FeedbackTone.WARNING,
                    showBorder = false,
                )
            }

            if (uiState.repositories.size > 3) {
                OutlinedTextField(
                    value = uiState.repoSearchQuery,
                    onValueChange = onSearchQueryChange,
                    placeholder = { Text(stringResource(R.string.sheet_filter_placeholder)) },
                    leadingIcon = { Icon(Icons.Rounded.Search, contentDescription = null) },
                    singleLine = true,
                    shape = MaterialTheme.shapes.medium,
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("onboarding_repo_search_field"),
                )
            }

            if (filteredRepos.isEmpty() && uiState.repositories.isNotEmpty()) {
                Text(
                    text = stringResource(R.string.onboarding_no_match, uiState.repoSearchQuery),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(vertical = 8.dp),
                )
            } else {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    filteredRepos.forEach { repo ->
                        val selected = uiState.cloneDraft.selectedRepo?.id == repo.id
                        AuthorizedRepoCard(
                            repo = repo,
                            selected = selected,
                            onClick = {
                                feedback?.play(FeedbackCue.ROCKER)
                                onSelectRepo(repo)
                            },
                        )
                    }
                }
            }

            uiState.cloneDraft.selectedRepo?.let { selectedRepo ->
                RepoValidationCard(
                    selectedRepo = selectedRepo,
                    validation = uiState.repoValidation,
                    onRetryValidation = { onRetryRepoValidation(selectedRepo) },
                    onReauthenticate = onSignInWithGitHub,
                    onConfirmValidatedRepo = {},
                    showConfirmButton = false,
                    onOpenGitHubRepoPicker = onOpenGitHubRepoPicker,
                )
            }
        }
    }
}

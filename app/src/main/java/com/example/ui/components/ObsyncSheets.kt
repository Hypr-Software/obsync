package com.example.ui.components

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.Logout
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.ErrorOutline
import androidx.compose.material.icons.rounded.ExpandLess
import androidx.compose.material.icons.rounded.ExpandMore
import androidx.compose.material.icons.rounded.Key
import androidx.compose.material.icons.rounded.OpenInBrowser
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import com.example.data.github.GitHubRepoDto
import com.example.data.prefs.AuthMethod
import com.example.feedback.FeedbackCue
import com.example.feedback.LocalTapticSoundEngine
import com.example.ui.ObsyncUiState
import com.example.ui.theme.ObsyncTheme

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun GitHubAuthAndRepoSheet(
    uiState: ObsyncUiState,
    onSignInWithFirebaseGitHub: () -> Unit,
    onOpenGitHubRepoPicker: () -> Unit,
    onLinkGitHubAfterCollision: () -> Unit,
    onReauthenticateGitHub: () -> Unit,
    onDismissAuthCollision: () -> Unit,
    onSignInWithPat: (String) -> Unit,
    onSignOut: () -> Unit,
    onRefreshRepos: () -> Unit,
    onSearchQueryChange: (String) -> Unit,
    onSelectRepo: (GitHubRepoDto) -> Unit,
    onRetryRepoValidation: (GitHubRepoDto) -> Unit,
    onConfirmValidatedRepo: () -> Unit,
    onToggleSubfolder: (Boolean) -> Unit,
    onDismiss: () -> Unit,
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val settings = uiState.settings
    val needsAuth = !settings.isSignedIn || !uiState.isGitHubAuthValid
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

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = MaterialTheme.colorScheme.surfaceContainerLow,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .padding(horizontal = 20.dp)
                .padding(bottom = 20.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = when {
                            needsAuth -> "Connect GitHub"
                            uiState.installationState.needsGitHubInstallation -> "Choose Repository"
                            uiState.repositories.size == 1 -> "Vault Repository"
                            else -> "Select Repository"
                        },
                        style = MaterialTheme.typography.headlineSmall,
                    )
                    Text(
                        text = when {
                            needsAuth -> "Sign in with GitHub to connect your vault."

                            uiState.installationState.needsGitHubInstallation ->
                                "Pick the repository you want Obsync to access."

                            uiState.repositories.size == 1 ->
                                "Ready to verify and clone your selected repository."

                            else -> "Choose which authorized repository to clone."
                        },
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                IconButton(
                    onClick = {
                        feedback?.play(FeedbackCue.UNDO)
                        onDismiss()
                    },
                    modifier = Modifier.testTag("close_github_sheet_button"),
                ) {
                    Icon(Icons.Rounded.Close, contentDescription = "Close GitHub sheet")
                }
            }

            if (needsAuth) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(max = 540.dp)
                        .verticalScroll(rememberScrollState()),
                ) {
                    GitHubSignInForm(
                        uiState = uiState,
                        onSignInWithGitHub = onSignInWithFirebaseGitHub,
                        onLinkGitHubAfterCollision = onLinkGitHubAfterCollision,
                        onReauthenticateGitHub = onReauthenticateGitHub,
                        onDismissAuthCollision = onDismissAuthCollision,
                        onSignInWithPat = onSignInWithPat,
                        onSignOut = onSignOut,
                    )
                }
            } else {
                Surface(
                    modifier = Modifier.fillMaxWidth(),
                    shape = MaterialTheme.shapes.medium,
                    color = MaterialTheme.colorScheme.surfaceContainer,
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                ) {
                    GitHubAccountHeaderRow(
                        avatarUrl = settings.githubAvatarUrl,
                        displayName = settings.githubDisplayName,
                        username = settings.githubUsername,
                        subtitle = "@${settings.githubUsername} · ${
                            if (settings.authMethod == AuthMethod.PAT) "Access Token" else "Connected"
                        }",
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
                        trailingContent = {
                            IconButton(
                                onClick = {
                                    feedback?.play(FeedbackCue.ROCKER)
                                    onRefreshRepos()
                                },
                                modifier = Modifier.testTag("refresh_repos_button"),
                            ) {
                                Icon(Icons.Rounded.Refresh, contentDescription = "Reload authorized repository")
                            }
                            IconButton(
                                onClick = onSignOut,
                                modifier = Modifier.testTag("sheet_sign_out_github_button"),
                            ) {
                                Icon(Icons.AutoMirrored.Rounded.Logout, contentDescription = "Sign out of GitHub")
                            }
                        },
                    )
                }

                if (uiState.repoErrorMessage.isNotBlank()) {
                    Text(
                        text = uiState.repoErrorMessage,
                        style = MaterialTheme.typography.bodyMedium,
                        color = ObsyncTheme.semantic.error,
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
                    GitHubInstallationPromptCard(
                        onOpenGitHubSelector = onOpenGitHubRepoPicker,
                        onRefreshRepos = onRefreshRepos,
                    )
                } else if (uiState.installationState.isOAuthAppMisconfigured) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(max = 360.dp)
                            .verticalScroll(rememberScrollState()),
                        verticalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        OutlinedButton(
                            onClick = {
                                feedback?.play(FeedbackCue.ROCKER)
                                onRefreshRepos()
                            },
                            shape = CircleShape,
                            modifier = Modifier
                                .fillMaxWidth()
                                .heightIn(min = 48.dp)
                                .testTag("retry_installation_check_button"),
                        ) {
                            Icon(Icons.Rounded.Refresh, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(modifier = Modifier.width(8.dp))
                            Text("Retry Repository Check")
                        }

                        PatFallbackSection(
                            uiState = uiState,
                            onSignInWithPat = onSignInWithPat,
                        )
                    }
                } else if (uiState.repositories.size == 1) {
                    val singleRepo = uiState.repositories.first()
                    if (uiState.installationState.repositorySelection.equals("all", ignoreCase = true)) {
                        InlineFeedbackBanner(
                            message = "GitHub currently grants access to all repositories. Use 'Select another repo on GitHub' below to restrict to only this repository.",
                            tone = FeedbackTone.WARNING,
                            showBorder = false,
                        )
                    }

                    AuthorizedRepoCard(
                        repo = singleRepo,
                        selected = true,
                        onClick = { onSelectRepo(singleRepo) },
                    )

                    RepoValidationCard(
                        selectedRepo = singleRepo,
                        validation = uiState.repoValidation,
                        onRetryValidation = { onRetryRepoValidation(singleRepo) },
                        onReauthenticate = onReauthenticateGitHub,
                        onConfirmValidatedRepo = onConfirmValidatedRepo,
                    )

                    if (settings.authMethod == AuthMethod.FIREBASE_GITHUB) {
                        OutlinedButton(
                            onClick = {
                                feedback?.play(FeedbackCue.ROCKER)
                                onOpenGitHubRepoPicker()
                            },
                            shape = CircleShape,
                            modifier = Modifier
                                .fillMaxWidth()
                                .heightIn(min = 48.dp)
                                .testTag("change_repo_on_github_button"),
                        ) {
                            Icon(Icons.Rounded.Settings, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(modifier = Modifier.width(8.dp))
                            Text("Select another repo on GitHub")
                        }
                    }
                } else {
                    if (uiState.repositories.size > 3) {
                        OutlinedTextField(
                            value = uiState.repoSearchQuery,
                            onValueChange = onSearchQueryChange,
                            placeholder = { Text("Filter authorized repositories...") },
                            leadingIcon = { Icon(Icons.Rounded.Search, contentDescription = null) },
                            singleLine = true,
                            shape = MaterialTheme.shapes.medium,
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("github_repo_search_field"),
                        )
                    }

                    LazyColumn(
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(min = 100.dp, max = 220.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        items(filteredRepos, key = { it.id }) { repo ->
                            val selected = uiState.cloneDraft.selectedRepo?.id == repo.id
                            AuthorizedRepoCard(
                                repo = repo,
                                selected = selected,
                                onClick = { onSelectRepo(repo) },
                            )
                        }
                    }

                    AnimatedVisibility(visible = uiState.cloneDraft.selectedRepo != null) {
                        uiState.cloneDraft.selectedRepo?.let { selectedRepo ->
                            RepoValidationCard(
                                selectedRepo = selectedRepo,
                                validation = uiState.repoValidation,
                                onRetryValidation = { onRetryRepoValidation(selectedRepo) },
                                onReauthenticate = onReauthenticateGitHub,
                                onConfirmValidatedRepo = onConfirmValidatedRepo,
                            )
                        }
                    }

                    if (settings.authMethod == AuthMethod.FIREBASE_GITHUB) {
                        OutlinedButton(
                            onClick = {
                                feedback?.play(FeedbackCue.ROCKER)
                                onOpenGitHubRepoPicker()
                            },
                            shape = CircleShape,
                            modifier = Modifier
                                .fillMaxWidth()
                                .heightIn(min = 48.dp)
                                .testTag("change_repo_on_github_button"),
                        ) {
                            Icon(Icons.Rounded.Settings, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(modifier = Modifier.width(8.dp))
                            Text("Select another repo on GitHub")
                        }
                    }
                }

                if (uiState.repositories.isNotEmpty()) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = "Create subfolder for repo",
                                style = MaterialTheme.typography.titleSmall,
                            )
                            Text(
                                text = "Clones into <folder>/<repo-name>",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        Switch(
                            checked = uiState.cloneDraft.cloneIntoSubfolder,
                            onCheckedChange = onToggleSubfolder,
                            modifier = Modifier.testTag("clone_subfolder_switch"),
                        )
                    }
                }
            }
        }
    }
}

@Composable
internal fun GitHubSignInForm(
    uiState: ObsyncUiState,
    onSignInWithGitHub: () -> Unit,
    onLinkGitHubAfterCollision: () -> Unit,
    onReauthenticateGitHub: () -> Unit,
    onDismissAuthCollision: () -> Unit,
    onSignInWithPat: (String) -> Unit,
    onSignOut: () -> Unit,
    showPrimaryButton: Boolean = true,
) {
    val authState = uiState.githubAuth
    val settings = uiState.settings
    val isExpiredSession = settings.isSignedIn && !uiState.isGitHubAuthValid
    val feedback = LocalTapticSoundEngine.current

    Column(
        modifier = Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        if (isExpiredSession) {
            GitHubExpiredSessionBanner(username = settings.githubUsername)
        }

        Surface(
            modifier = Modifier.fillMaxWidth(),
            shape = MaterialTheme.shapes.large,
            color = MaterialTheme.colorScheme.surfaceContainer,
            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
        ) {
            Column(
                modifier = Modifier.padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Text(
                    text = if (isExpiredSession) "Refresh GitHub Access" else "GitHub Account",
                    style = MaterialTheme.typography.titleMedium,
                )
                Text(
                    text = if (isExpiredSession) {
                        "Sign in again to renew access for your vault repository."
                    } else {
                        "Sign in with GitHub, then choose the repository you want to sync."
                    },
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )

                if (showPrimaryButton) {
                    Button(
                        onClick = {
                            feedback?.play(FeedbackCue.ROCKER)
                            if (isExpiredSession && settings.authMethod == AuthMethod.FIREBASE_GITHUB) {
                                onReauthenticateGitHub()
                            } else {
                                onSignInWithGitHub()
                            }
                        },
                        enabled = !authState.isBusy,
                        shape = CircleShape,
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(min = 50.dp)
                            .testTag("firebase_github_signin_button"),
                    ) {
                        if (authState.isAuthenticating || authState.isReauthenticating) {
                            CircularProgressIndicator(
                                modifier = Modifier.size(18.dp),
                                strokeWidth = 2.dp,
                                color = MaterialTheme.colorScheme.onPrimary,
                            )
                            Spacer(modifier = Modifier.width(8.dp))
                            Text(if (isExpiredSession) "Refreshing..." else "Signing in...")
                        } else {
                            Icon(
                                imageVector = Icons.Rounded.OpenInBrowser,
                                contentDescription = null,
                                modifier = Modifier.size(18.dp),
                            )
                            Spacer(modifier = Modifier.width(8.dp))
                            Text(if (isExpiredSession) "Refresh GitHub Session" else "Sign in with GitHub")
                        }
                    }
                }

                if (isExpiredSession) {
                    OutlinedButton(
                        onClick = onSignOut,
                        shape = CircleShape,
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(min = 48.dp)
                            .testTag("switch_github_account_button"),
                    ) {
                        Text("Sign Out & Switch Account")
                    }
                }
            }
        }

        AnimatedVisibility(visible = authState.hasCollision) {
            GitHubCollisionCard(
                authState = authState,
                onLinkGitHubAfterCollision = onLinkGitHubAfterCollision,
                onDismissAuthCollision = onDismissAuthCollision,
                cardTestTag = "github_collision_card",
                linkButtonTestTag = "link_github_account_button",
                dismissButtonTestTag = "dismiss_collision_button",
            )
        }

        if (authState.noticeMessage.isNotBlank()) {
            InlineFeedbackBanner(
                message = authState.noticeMessage,
                tone = FeedbackTone.WARNING,
                icon = Icons.Rounded.ErrorOutline,
                iconContentDescription = "Sign-in notice",
                showBorder = false,
            )
        }

        if (authState.errorMessage.isNotBlank()) {
            InlineFeedbackBanner(
                message = authState.errorMessage,
                tone = FeedbackTone.ERROR,
                iconContentDescription = "Authentication error",
                showBorder = false,
                modifier = Modifier.testTag("sheet_github_auth_error_banner"),
            )
        }

        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)

        PatFallbackSection(
            uiState = uiState,
            onSignInWithPat = onSignInWithPat,
        )
    }
}

@Composable
internal fun PatFallbackSection(
    uiState: ObsyncUiState,
    onSignInWithPat: (String) -> Unit,
) {
    var showPatFallback by remember { mutableStateOf(false) }
    var patToken by remember { mutableStateOf("") }
    val feedback = LocalTapticSoundEngine.current

    Column(modifier = Modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = 48.dp)
                .clip(MaterialTheme.shapes.medium)
                .clickable {
                    feedback?.play(FeedbackCue.ROCKER)
                    showPatFallback = !showPatFallback
                }
                .padding(horizontal = 4.dp, vertical = 8.dp)
                .testTag("toggle_pat_fallback_button"),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Icon(
                    imageVector = Icons.Rounded.Key,
                    contentDescription = null,
                    modifier = Modifier.size(18.dp),
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Text(
                    text = "Use Personal Access Token (Fallback)",
                    style = MaterialTheme.typography.titleSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            Icon(
                imageVector = if (showPatFallback) Icons.Rounded.ExpandLess else Icons.Rounded.ExpandMore,
                contentDescription = if (showPatFallback) "Hide token fallback" else "Show token fallback",
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }

        AnimatedVisibility(visible = showPatFallback) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = 8.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Text(
                    text = "Fallback only: create a fine-grained PAT scoped to a single repository on GitHub (Contents: Read and write, Metadata: Read-only).",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )

                GitHubPatFormFields(
                    patToken = patToken,
                    onPatTokenChange = { patToken = it },
                    patErrorMessage = uiState.patErrorMessage,
                    isValidatingPat = uiState.isValidatingPat,
                    onConnectWithPat = { onSignInWithPat(patToken) },
                    inputTestTag = "pat_token_input",
                    buttonTestTag = "pat_connect_button",
                    useFilledButton = false,
                    connectLabel = "Connect with Fallback Token",
                )
            }
        }
    }
}

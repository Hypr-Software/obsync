package com.example.ui.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.ErrorOutline
import androidx.compose.material.icons.rounded.Key
import androidx.compose.material.icons.rounded.Link
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import coil.compose.AsyncImage
import com.example.feedback.FeedbackCue
import com.example.feedback.LocalTapticSoundEngine
import com.example.ui.FirebaseGitHubAuthUiState
import com.example.ui.theme.ObsyncTheme

@Composable
internal fun GitHubExpiredSessionBanner(
    username: String,
    modifier: Modifier = Modifier,
    messageSuffix: String = "to continue syncing.",
) {
    InlineFeedbackBanner(
        message = "Your GitHub session for @$username expired. Sign in again $messageSuffix",
        tone = FeedbackTone.WARNING,
        icon = Icons.Rounded.ErrorOutline,
        iconContentDescription = "Session expired",
        showBorder = false,
        modifier = modifier,
    )
}

@Composable
internal fun GitHubCollisionCard(
    authState: FirebaseGitHubAuthUiState,
    onLinkGitHubAfterCollision: () -> Unit,
    onDismissAuthCollision: () -> Unit,
    cardTestTag: String,
    linkButtonTestTag: String,
    dismissButtonTestTag: String,
    modifier: Modifier = Modifier,
) {
    val feedback = LocalTapticSoundEngine.current

    Surface(
        modifier = modifier
            .fillMaxWidth()
            .testTag(cardTestTag),
        shape = MaterialTheme.shapes.medium,
        color = ObsyncTheme.semantic.warningContainer,
        border = BorderStroke(1.dp, ObsyncTheme.semantic.warning.copy(alpha = 0.45f)),
    ) {
        Column(
            modifier = Modifier.padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Icon(
                    imageVector = Icons.Rounded.Link,
                    contentDescription = "Account linking required",
                    tint = ObsyncTheme.semantic.warning,
                    modifier = Modifier.size(18.dp),
                )
                Text(
                    text = "Account Already Exists",
                    style = MaterialTheme.typography.titleSmall,
                    color = ObsyncTheme.semantic.warning,
                )
            }
            Text(
                text = authState.collisionMessage,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurface,
            )
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Button(
                    onClick = {
                        feedback?.play(FeedbackCue.ROCKER)
                        onLinkGitHubAfterCollision()
                    },
                    enabled = !authState.isBusy,
                    shape = CircleShape,
                    modifier = Modifier
                        .weight(1f)
                        .heightIn(min = 48.dp)
                        .testTag(linkButtonTestTag),
                ) {
                    if (authState.isLinkingAccount) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(16.dp),
                            strokeWidth = 2.dp,
                            color = MaterialTheme.colorScheme.onPrimary,
                        )
                    } else {
                        Text(
                            text = if (authState.hasSignedInFirebaseUser) {
                                "Link GitHub"
                            } else {
                                "Sign In & Link"
                            },
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
                OutlinedButton(
                    onClick = onDismissAuthCollision,
                    shape = CircleShape,
                    modifier = Modifier
                        .heightIn(min = 48.dp)
                        .testTag(dismissButtonTestTag),
                ) {
                    Text("Dismiss")
                }
            }
        }
    }
}

@Composable
internal fun GitHubPatFormFields(
    patToken: String,
    onPatTokenChange: (String) -> Unit,
    patErrorMessage: String,
    isValidatingPat: Boolean,
    onConnectWithPat: () -> Unit,
    inputTestTag: String,
    buttonTestTag: String,
    useFilledButton: Boolean,
    connectLabel: String,
    errorTestTag: String? = null,
    retryLabel: String = connectLabel,
) {
    val feedback = LocalTapticSoundEngine.current

    OutlinedTextField(
        value = patToken,
        onValueChange = onPatTokenChange,
        label = { Text("GitHub Personal Access Token") },
        placeholder = { Text("github_pat_... or ghp_...") },
        leadingIcon = { Icon(Icons.Rounded.Key, contentDescription = null) },
        visualTransformation = PasswordVisualTransformation(),
        singleLine = true,
        shape = MaterialTheme.shapes.medium,
        modifier = Modifier
            .fillMaxWidth()
            .testTag(inputTestTag),
    )

    if (patErrorMessage.isNotBlank()) {
        InlineFeedbackBanner(
            message = patErrorMessage,
            tone = FeedbackTone.ERROR,
            iconContentDescription = "Token error",
            showBorder = false,
            modifier = if (errorTestTag != null) Modifier.testTag(errorTestTag) else Modifier,
        )
    }

    val buttonAction = {
        feedback?.play(FeedbackCue.ROCKER)
        onConnectWithPat()
    }
    val buttonEnabled = !isValidatingPat && patToken.isNotBlank()
    val buttonModifier = Modifier
        .fillMaxWidth()
        .heightIn(min = 48.dp)
        .testTag(buttonTestTag)
    val label = if (patErrorMessage.isNotBlank()) retryLabel else connectLabel

    if (useFilledButton) {
        Button(
            onClick = buttonAction,
            enabled = buttonEnabled,
            shape = CircleShape,
            modifier = buttonModifier,
        ) {
            if (isValidatingPat) {
                CircularProgressIndicator(
                    modifier = Modifier.size(18.dp),
                    strokeWidth = 2.dp,
                    color = MaterialTheme.colorScheme.onPrimary,
                )
            } else {
                Text(label)
            }
        }
    } else {
        OutlinedButton(
            onClick = buttonAction,
            enabled = buttonEnabled,
            shape = CircleShape,
            modifier = buttonModifier,
        ) {
            if (isValidatingPat) {
                CircularProgressIndicator(
                    modifier = Modifier.size(18.dp),
                    strokeWidth = 2.dp,
                )
            } else {
                Text(label)
            }
        }
    }
}

@Composable
internal fun GitHubAccountHeaderRow(
    avatarUrl: String,
    displayName: String,
    username: String,
    subtitle: String,
    avatarSize: Dp = 36.dp,
    modifier: Modifier = Modifier,
    trailingContent: (@Composable RowScope.() -> Unit)? = null,
) {
    Row(
        modifier = modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        if (avatarUrl.isNotBlank()) {
            AsyncImage(
                model = avatarUrl,
                contentDescription = "GitHub profile avatar",
                modifier = Modifier
                    .size(avatarSize)
                    .clip(CircleShape),
            )
        }
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = displayName.ifBlank { username },
                style = MaterialTheme.typography.titleSmall,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                text = subtitle,
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        if (trailingContent != null) {
            trailingContent()
        }
    }
}

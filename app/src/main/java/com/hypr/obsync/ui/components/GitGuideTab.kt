package com.hypr.obsync.ui.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Security
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.hypr.obsync.R
import com.hypr.obsync.engine.GitHygieneCommand
import com.hypr.obsync.engine.GitHygienePlaybook
import com.hypr.obsync.engine.RepoGitConfigState
import com.hypr.obsync.feedback.FeedbackCue
import com.hypr.obsync.feedback.LocalTapticSoundEngine
import com.hypr.obsync.ui.theme.ObsyncTheme

@Composable
fun GitGuideTab(
    configState: RepoGitConfigState,
    isApplying: Boolean,
    isWindows: Boolean,
    autoNormalizeCrlf: Boolean,
    onSetWindows: (Boolean) -> Unit,
    onToggleAutoNormalize: (Boolean) -> Unit,
    onRefreshConfig: () -> Unit,
    onApplyHardenedConfig: () -> Unit,
) {
    val feedback = LocalTapticSoundEngine.current
    val commands = remember(isWindows) { GitHygienePlaybook.commands(isWindows) }

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        item(key = "vault_config_card") {
            Surface(
                modifier = Modifier.fillMaxWidth(),
                shape = MaterialTheme.shapes.large,
                color = MaterialTheme.colorScheme.surfaceContainerLow,
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
            ) {
                Column(
                    modifier = Modifier.padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.Security,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.primary,
                                modifier = Modifier.size(20.dp),
                            )
                            Text(
                                text = stringResource(R.string.engine_guide_config_title),
                                style = MaterialTheme.typography.titleMedium,
                            )
                        }
                        if (configState.hasActiveVault) {
                            EngineBadgePill(
                                label = stringResource(
                                    if (configState.isFullyHardened) {
                                        R.string.engine_guide_hardened
                                    } else {
                                        R.string.engine_guide_needs_tuning
                                    },
                                ),
                                containerColor = if (configState.isFullyHardened) {
                                    ObsyncTheme.semantic.successContainer
                                } else {
                                    ObsyncTheme.semantic.warningContainer
                                },
                                contentColor = if (configState.isFullyHardened) {
                                    ObsyncTheme.semantic.success
                                } else {
                                    ObsyncTheme.semantic.warning
                                },
                            )
                        }
                    }

                    if (!configState.hasActiveVault) {
                        Text(
                            text = stringResource(R.string.engine_guide_no_vault),
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    } else {
                        ConfigKeyRow("pull.rebase", configState.pullRebase.ifBlank { "unset" })
                        ConfigKeyRow("rebase.autoStash", configState.rebaseAutoStash.ifBlank { "unset" })
                        ConfigKeyRow("core.autocrlf", configState.coreAutocrlf.ifBlank { "unset" })
                        ConfigKeyRow("core.fileMode", configState.coreFileMode.ifBlank { "unset" })

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            OutlinedButton(
                                onClick = {
                                    feedback?.play(FeedbackCue.ROCKER)
                                    onRefreshConfig()
                                },
                                shape = CircleShape,
                                modifier = Modifier.heightIn(min = 48.dp),
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.Refresh,
                                    contentDescription = stringResource(R.string.engine_guide_refresh),
                                    modifier = Modifier.size(18.dp),
                                )
                            }
                            Button(
                                onClick = {
                                    feedback?.play(FeedbackCue.ROCKER)
                                    onApplyHardenedConfig()
                                },
                                enabled = !isApplying,
                                shape = CircleShape,
                                modifier = Modifier
                                    .weight(1f)
                                    .heightIn(min = 48.dp)
                                    .testTag("engine_apply_git_config_button"),
                            ) {
                                if (isApplying) {
                                    CircularProgressIndicator(
                                        modifier = Modifier.size(16.dp),
                                        strokeWidth = 2.dp,
                                        color = MaterialTheme.colorScheme.onPrimary,
                                    )
                                    Spacer(modifier = Modifier.width(8.dp))
                                    Text(stringResource(R.string.engine_guide_applying))
                                } else {
                                    Text(stringResource(R.string.engine_guide_apply))
                                }
                            }
                        }
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = stringResource(R.string.engine_guide_crlf_toggle),
                                style = MaterialTheme.typography.titleMedium,
                            )
                            Text(
                                text = stringResource(R.string.engine_guide_crlf_desc),
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        Spacer(modifier = Modifier.width(12.dp))
                        Switch(
                            checked = autoNormalizeCrlf,
                            onCheckedChange = onToggleAutoNormalize,
                            modifier = Modifier.testTag("engine_crlf_normalize_switch"),
                        )
                    }
                }
            }
        }

        item(key = "os_switch") {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    text = stringResource(R.string.engine_guide_playbook_title),
                    style = MaterialTheme.typography.titleMedium,
                )
                SingleChoiceSegmentedButtonRow(modifier = Modifier.fillMaxWidth()) {
                    SegmentedButton(
                        selected = !isWindows,
                        onClick = { onSetWindows(false) },
                        shape = SegmentedButtonDefaults.itemShape(0, 2),
                        modifier = Modifier
                            .heightIn(min = 48.dp)
                            .testTag("guide_os_unix"),
                    ) {
                        Text(stringResource(R.string.engine_guide_os_unix))
                    }
                    SegmentedButton(
                        selected = isWindows,
                        onClick = { onSetWindows(true) },
                        shape = SegmentedButtonDefaults.itemShape(1, 2),
                        modifier = Modifier
                            .heightIn(min = 48.dp)
                            .testTag("guide_os_windows"),
                    ) {
                        Text(stringResource(R.string.engine_guide_os_windows))
                    }
                }
            }
        }

        items(commands, key = { it.id }) { cmd ->
            GitCommandCard(command = cmd)
        }

        item(key = "bottom_space") {
            Spacer(modifier = Modifier.height(12.dp))
        }
    }
}

@Composable
private fun ConfigKeyRow(key: String, value: String) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        Text(
            text = key,
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Text(
            text = value,
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.onSurface,
        )
    }
}

@Composable
private fun GitCommandCard(command: GitHygieneCommand) {
    val clipboard = LocalClipboardManager.current
    val feedback = LocalTapticSoundEngine.current
    var copied by remember(command.command) { mutableStateOf(false) }

    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = MaterialTheme.shapes.large,
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
    ) {
        Column(
            modifier = Modifier.padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = command.title,
                    style = MaterialTheme.typography.titleMedium,
                    modifier = Modifier.weight(1f),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                EngineBadgePill(
                    label = command.phaseTag,
                    containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
                    contentColor = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            Text(
                text = command.rationale,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Surface(
                modifier = Modifier.fillMaxWidth(),
                shape = MaterialTheme.shapes.small,
                color = MaterialTheme.colorScheme.surfaceContainerLowest,
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(start = 12.dp, end = 4.dp, top = 4.dp, bottom = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Text(
                        text = command.command,
                        style = MaterialTheme.typography.labelSmall,
                        modifier = Modifier
                            .weight(1f)
                            .horizontalScroll(rememberScrollState()),
                    )
                    IconButton(
                        onClick = {
                            feedback?.play(FeedbackCue.ROCKER)
                            clipboard.setText(AnnotatedString(command.command))
                            copied = true
                        },
                        modifier = Modifier.testTag("copy_cmd_${command.id}"),
                    ) {
                        Icon(
                            imageVector = if (copied) Icons.Rounded.CheckCircle else Icons.Rounded.ContentCopy,
                            contentDescription = stringResource(
                                if (copied) R.string.engine_guide_copied else R.string.engine_guide_copy_cmd,
                            ),
                            tint = if (copied) ObsyncTheme.semantic.success else MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.size(18.dp),
                        )
                    }
                }
            }
        }
    }
}

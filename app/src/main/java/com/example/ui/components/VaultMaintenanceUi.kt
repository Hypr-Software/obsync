package com.example.ui.components

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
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
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.ExpandLess
import androidx.compose.material.icons.rounded.ExpandMore
import androidx.compose.material.icons.rounded.Terminal
import androidx.compose.material.icons.rounded.WarningAmber
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.feedback.FeedbackCue
import com.example.feedback.LocalTapticSoundEngine
import com.example.git.ConflictEntry
import com.example.git.ConflictResolutionChoice
import com.example.git.DiffLineType
import com.example.git.GitBinaryDiagnostic
import com.example.sync.PillToastTone
import com.example.ui.theme.ObsyncTheme

@Composable
fun GitBinaryErrorCard(
    diagnostic: GitBinaryDiagnostic,
    onRetry: (() -> Unit)? = null,
) {
    val feedback = LocalTapticSoundEngine.current
    MonochromeCard(
        modifier = Modifier.testTag("card_git_binary_error"),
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
                    imageVector = Icons.Rounded.Terminal,
                    contentDescription = "Native Git binary status",
                    tint = ObsyncTheme.semantic.error,
                    modifier = Modifier.size(20.dp),
                )
                Text(
                    text = "Native Git Unavailable",
                    style = MaterialTheme.typography.titleLarge,
                )
            }
            SemanticStatePill(label = "Error", tone = PillToastTone.ERROR)
        }

        Spacer(modifier = Modifier.height(10.dp))
        InlineFeedbackBanner(
            message = diagnostic.errorMessage.ifBlank { "Unable to execute bundled Git binary." },
            subtitle = diagnostic.binaryPath.takeIf { it.isNotBlank() },
            tone = FeedbackTone.ERROR,
            iconContentDescription = "Git binary error",
            showBorder = false,
        )

        if (onRetry != null) {
            Spacer(modifier = Modifier.height(10.dp))
            OutlinedButton(
                onClick = {
                    feedback?.play(FeedbackCue.ROCKER)
                    onRetry()
                },
                shape = CircleShape,
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 48.dp)
                    .testTag("retry_git_binary_button"),
            ) {
                Text("Retry Git Check")
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ConflictResolverSheet(
    conflicts: List<ConflictEntry>,
    resolvingPath: String?,
    onResolve: (ConflictEntry, ConflictResolutionChoice) -> Unit,
    onDismiss: () -> Unit,
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)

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
                        text = "Resolve Conflicts (${conflicts.size})",
                        style = MaterialTheme.typography.headlineSmall,
                    )
                    Text(
                        text = "Compare your local note against the incoming remote copy",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                IconButton(
                    onClick = onDismiss,
                    modifier = Modifier.testTag("close_conflict_resolver_button"),
                ) {
                    Icon(Icons.Rounded.Close, contentDescription = "Close conflict resolver")
                }
            }

            if (conflicts.isEmpty()) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(vertical = 32.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        text = "No remaining sync conflicts.",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            } else {
                LazyColumn(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(max = 520.dp),
                    contentPadding = PaddingValues(bottom = 12.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    itemsIndexed(conflicts, key = { _, item -> item.conflictRelPath }) { index, entry ->
                        ConflictEntryCard(
                            entry = entry,
                            index = index,
                            initiallyExpanded = index == 0,
                            isBusy = resolvingPath == entry.conflictRelPath,
                            anyBusy = resolvingPath != null,
                            onResolve = { choice -> onResolve(entry, choice) },
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun ConflictEntryCard(
    entry: ConflictEntry,
    index: Int,
    initiallyExpanded: Boolean,
    isBusy: Boolean,
    anyBusy: Boolean,
    onResolve: (ConflictResolutionChoice) -> Unit,
) {
    var diffExpanded by remember(entry.conflictRelPath) { mutableStateOf(initiallyExpanded) }
    val feedback = LocalTapticSoundEngine.current
    val addedCount = remember(entry.diffLines) { entry.diffLines.count { it.type == DiffLineType.ADDED } }
    val removedCount = remember(entry.diffLines) { entry.diffLines.count { it.type == DiffLineType.REMOVED } }

    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .testTag("conflict_entry_card_$index"),
        shape = MaterialTheme.shapes.large,
        color = MaterialTheme.colorScheme.surfaceContainer,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
    ) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(MaterialTheme.shapes.small)
                    .clickable {
                        feedback?.play(FeedbackCue.ROCKER)
                        diffExpanded = !diffExpanded
                    }
                    .padding(vertical = 2.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    modifier = Modifier.weight(1f),
                ) {
                    Icon(
                        imageVector = Icons.Rounded.WarningAmber,
                        contentDescription = "Conflict",
                        tint = ObsyncTheme.semantic.warning,
                        modifier = Modifier.size(18.dp),
                    )
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = entry.primaryRelPath,
                            style = MaterialTheme.typography.titleMedium,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                        )
                        Text(
                            text = "Remote copy · ${entry.timestampLabel}",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    if (!entry.isTooLargeForDiff) {
                        Text(
                            text = "-$removedCount +$addedCount",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    Icon(
                        imageVector = if (diffExpanded) Icons.Rounded.ExpandLess else Icons.Rounded.ExpandMore,
                        contentDescription = if (diffExpanded) "Hide diff" else "Show diff",
                    )
                }
            }

            AnimatedVisibility(visible = diffExpanded) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(MaterialTheme.shapes.medium)
                        .background(MaterialTheme.colorScheme.surfaceContainerLowest)
                        .padding(10.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        Text(
                            text = "- Local",
                            style = MaterialTheme.typography.labelSmall,
                            color = ObsyncTheme.semantic.error,
                        )
                        Text(
                            text = "+ Remote",
                            style = MaterialTheme.typography.labelSmall,
                            color = ObsyncTheme.semantic.success,
                        )
                    }
                    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)

                    when {
                        entry.isTooLargeForDiff -> {
                            Text(
                                text = "File is too large for inline diff preview. Choose Keep Local, Keep Remote, or Keep Both below.",
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }

                        entry.diffLines.isEmpty() -> {
                            Text(
                                text = "Files are identical in text.",
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }

                        else -> {
                            val maxLines = 180
                            val visibleLines = remember(entry.diffLines) { entry.diffLines.take(maxLines) }
                            Column(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .heightIn(max = 220.dp)
                                    .horizontalScroll(rememberScrollState()),
                            ) {
                                visibleLines.forEach { line ->
                                    val (bgColor, prefix, textColor) = when (line.type) {
                                        DiffLineType.ADDED -> Triple(
                                            ObsyncTheme.semantic.successContainer.copy(alpha = 0.65f),
                                            "+ ",
                                            ObsyncTheme.semantic.success,
                                        )

                                        DiffLineType.REMOVED -> Triple(
                                            ObsyncTheme.semantic.errorContainer.copy(alpha = 0.65f),
                                            "- ",
                                            ObsyncTheme.semantic.error,
                                        )

                                        DiffLineType.CONTEXT -> Triple(
                                            Color.Transparent,
                                            "  ",
                                            MaterialTheme.colorScheme.onSurfaceVariant,
                                        )
                                    }
                                    Text(
                                        text = "$prefix${line.text}",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = textColor,
                                        softWrap = false,
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .background(bgColor)
                                            .padding(horizontal = 4.dp, vertical = 1.dp),
                                    )
                                }
                                if (entry.diffLines.size > maxLines) {
                                    Text(
                                        text = "... ${entry.diffLines.size - maxLines} more lines omitted ...",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        modifier = Modifier.padding(top = 4.dp),
                                    )
                                }
                            }
                        }
                    }
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                OutlinedButton(
                    onClick = {
                        feedback?.play(FeedbackCue.ROCKER)
                        onResolve(ConflictResolutionChoice.KEEP_LOCAL)
                    },
                    enabled = !anyBusy,
                    shape = CircleShape,
                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 0.dp),
                    modifier = Modifier
                        .weight(1f)
                        .heightIn(min = 48.dp)
                        .testTag("conflict_keep_local_$index"),
                ) {
                    Text(
                        text = "Keep Local",
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                OutlinedButton(
                    onClick = {
                        feedback?.play(FeedbackCue.ROCKER)
                        onResolve(ConflictResolutionChoice.KEEP_REMOTE)
                    },
                    enabled = !anyBusy,
                    shape = CircleShape,
                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 0.dp),
                    modifier = Modifier
                        .weight(1f)
                        .heightIn(min = 48.dp)
                        .testTag("conflict_keep_remote_$index"),
                ) {
                    Text(
                        text = "Keep Remote",
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }

            Button(
                onClick = {
                    feedback?.play(FeedbackCue.ROCKER)
                    onResolve(ConflictResolutionChoice.KEEP_BOTH)
                },
                enabled = !anyBusy,
                shape = CircleShape,
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 48.dp)
                    .testTag("conflict_keep_both_$index"),
            ) {
                if (isBusy) {
                    CircularProgressIndicator(
                        modifier = Modifier.size(18.dp),
                        strokeWidth = 2.dp,
                        color = MaterialTheme.colorScheme.onPrimary,
                    )
                    Spacer(modifier = Modifier.width(8.dp))
                    Text("Resolving...")
                } else {
                    Text("Keep Both (Append Remote Below Divider)")
                }
            }
        }
    }
}

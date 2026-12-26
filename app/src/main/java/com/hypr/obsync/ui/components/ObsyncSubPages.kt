package com.hypr.obsync.ui.components

import androidx.activity.compose.BackHandler
import androidx.annotation.StringRes
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowRight
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.DeleteSweep
import androidx.compose.material.icons.rounded.ExpandLess
import androidx.compose.material.icons.rounded.ExpandMore
import androidx.compose.material.icons.rounded.History
import androidx.compose.material.icons.rounded.OpenInBrowser
import androidx.compose.material.icons.rounded.RuleFolder
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.InputChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import com.hypr.obsync.R
import com.hypr.obsync.config.DistributionConfig
import com.hypr.obsync.data.local.SyncLogEntity
import com.hypr.obsync.data.local.SyncOutcome
import com.hypr.obsync.data.prefs.AuthMethod
import com.hypr.obsync.feedback.FeedbackCue
import com.hypr.obsync.feedback.LocalTapticSoundEngine
import com.hypr.obsync.git.VaultMaintenanceEngine
import com.hypr.obsync.ui.ObsyncUiState
import com.hypr.obsync.ui.screens.SubtleDotMatrixBackground
import com.hypr.obsync.ui.theme.HeroCanvasBlack
import com.hypr.obsync.ui.theme.ObsyncTheme
import kotlinx.coroutines.launch
import java.text.DateFormat
import java.util.Date
import kotlin.math.roundToInt

@Composable
fun GitignoreNavCard(
    activePatterns: List<String>,
    onClick: () -> Unit,
) {
    val feedback = LocalTapticSoundEngine.current
    val presetPatterns = remember { VaultMaintenanceEngine.OBSIDIAN_GITIGNORE_PRESETS.map { it.pattern }.toSet() }
    val activeSet = remember(activePatterns) { activePatterns.toSet() }
    val customCount = remember(activePatterns) { activePatterns.count { it !in presetPatterns } }
    val enabledPresetsCount = remember(activePatterns) {
        VaultMaintenanceEngine.OBSIDIAN_GITIGNORE_PRESETS.count { it.pattern in activeSet }
    }

    MonochromeCard(
        modifier = Modifier.testTag("card_gitignore"),
        contentPadding = PaddingValues(horizontal = 18.dp, vertical = 16.dp),
        onClick = {
            feedback?.play(FeedbackCue.ROCKER)
            onClick()
        },
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp),
                modifier = Modifier.weight(1f),
            ) {
                Icon(
                    imageVector = Icons.Rounded.RuleFolder,
                    contentDescription = null,
                    modifier = Modifier.size(22.dp),
                    tint = MaterialTheme.colorScheme.primary,
                )
                Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text(
                        text = stringResource(R.string.gitignore_title),
                        style = MaterialTheme.typography.titleMedium,
                    )
                    Text(
                        text = stringResource(R.string.gitignore_nav_summary, enabledPresetsCount, customCount),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
            Icon(
                imageVector = Icons.AutoMirrored.Rounded.KeyboardArrowRight,
                contentDescription = stringResource(R.string.gitignore_open_icon),
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

@Composable
fun SyncHistoryNavCard(
    logCount: Int,
    onClick: () -> Unit,
) {
    val feedback = LocalTapticSoundEngine.current

    MonochromeCard(
        modifier = Modifier.testTag("card_sync_history"),
        contentPadding = PaddingValues(horizontal = 18.dp, vertical = 16.dp),
        onClick = {
            feedback?.play(FeedbackCue.ROCKER)
            onClick()
        },
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp),
                modifier = Modifier.weight(1f),
            ) {
                Icon(
                    imageVector = Icons.Rounded.History,
                    contentDescription = null,
                    modifier = Modifier.size(22.dp),
                    tint = MaterialTheme.colorScheme.primary,
                )
                Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text(
                        text = stringResource(R.string.sync_history_title),
                        style = MaterialTheme.typography.titleMedium,
                    )
                    Text(
                        text = if (logCount == 0) {
                            stringResource(R.string.history_no_events)
                        } else {
                            pluralStringResource(R.plurals.history_event_count, logCount, logCount)
                        },
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
            Icon(
                imageVector = Icons.AutoMirrored.Rounded.KeyboardArrowRight,
                contentDescription = stringResource(R.string.history_open_icon),
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

@Composable
internal fun SlideOverDragSurface(
    onBack: () -> Unit,
    testTag: String,
    enableSwipeDismiss: Boolean = true,
    content: @Composable () -> Unit,
) {
    val density = LocalDensity.current
    val scope = rememberCoroutineScope()
    val dragOffsetX = remember { Animatable(0f) }
    var pageWidthPx by remember { mutableFloatStateOf(0f) }

    BackHandler(onBack = onBack)

    Surface(
        modifier = Modifier
            .fillMaxSize()
            .onSizeChanged { pageWidthPx = it.width.toFloat() }
            .offset { IntOffset(dragOffsetX.value.roundToInt(), 0) }
            .pointerInput(enableSwipeDismiss) {
                if (!enableSwipeDismiss) return@pointerInput
                var totalDrag = 0f
                detectHorizontalDragGestures(
                    onDragStart = { totalDrag = 0f },
                    onHorizontalDrag = { change, dragAmount ->
                        val next = (dragOffsetX.value + dragAmount).coerceAtLeast(0f)
                        if (next > 0f || dragAmount > 0f) {
                            change.consume()
                            totalDrag += dragAmount
                            scope.launch { dragOffsetX.snapTo(next) }
                        }
                    },
                    onDragCancel = {
                        scope.launch {
                            dragOffsetX.animateTo(
                                0f,
                                animationSpec = spring(stiffness = Spring.StiffnessMediumLow),
                            )
                        }
                    },
                    onDragEnd = {
                        val threshold = with(density) { 88.dp.toPx() }
                        val dismissTarget = if (pageWidthPx > 0f) pageWidthPx else threshold * 4f
                        if (dragOffsetX.value > threshold || totalDrag > threshold) {
                            scope.launch {
                                dragOffsetX.animateTo(
                                    dismissTarget,
                                    animationSpec = spring(stiffness = Spring.StiffnessMedium),
                                )
                                onBack()
                            }
                        } else {
                            scope.launch {
                                dragOffsetX.animateTo(
                                    0f,
                                    animationSpec = spring(stiffness = Spring.StiffnessMediumLow),
                                )
                            }
                        }
                    },
                )
            }
            .testTag(testTag),
        color = HeroCanvasBlack,
    ) {
        content()
    }
}

@Composable
private fun SlideOverSubPageScaffold(
    title: String,
    subtitle: String,
    onBack: () -> Unit,
    testTag: String,
    actions: @Composable RowScope.() -> Unit = {},
    content: @Composable () -> Unit,
) {
    SlideOverDragSurface(
        onBack = onBack,
        testTag = testTag,
    ) {
        Box(
            modifier = Modifier.fillMaxSize(),
            contentAlignment = Alignment.TopCenter,
        ) {
            Column(
                modifier = Modifier
                    .widthIn(max = 640.dp)
                    .fillMaxSize()
                    .windowInsetsPadding(
                        WindowInsets.safeDrawing.only(WindowInsetsSides.Top + WindowInsetsSides.Horizontal),
                    ),
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 8.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    IconButton(
                        onClick = onBack,
                        modifier = Modifier
                            .size(48.dp)
                            .testTag("${testTag}_back_button"),
                    ) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Rounded.ArrowBack,
                            contentDescription = stringResource(R.string.common_back),
                            tint = MaterialTheme.colorScheme.onBackground,
                        )
                    }
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = title,
                            style = MaterialTheme.typography.headlineSmall,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        Text(
                            text = subtitle,
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                    actions()
                }

                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)

                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .weight(1f)
                        .navigationBarsPadding(),
                ) {
                    content()
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun GitignorePage(
    activePatterns: List<String>,
    isUpdating: Boolean,
    onTogglePattern: (String, Boolean) -> Unit,
    onBack: () -> Unit,
) {
    var customInput by remember { mutableStateOf("") }
    val feedback = LocalTapticSoundEngine.current

    val presetPatterns = remember { VaultMaintenanceEngine.OBSIDIAN_GITIGNORE_PRESETS.map { it.pattern }.toSet() }
    val activeSet = remember(activePatterns) { activePatterns.toSet() }
    val customPatterns = remember(activePatterns) { activePatterns.filter { it !in presetPatterns } }

    SlideOverSubPageScaffold(
        title = stringResource(R.string.gitignore_title),
        subtitle = stringResource(R.string.gitignore_subtitle),
        onBack = onBack,
        testTag = "page_gitignore",
        actions = {
            if (isUpdating) {
                Box(
                    modifier = Modifier.size(48.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    CircularProgressIndicator(
                        modifier = Modifier.size(18.dp),
                        strokeWidth = 2.dp,
                    )
                }
            }
        },
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .imePadding()
                .padding(horizontal = 20.dp, vertical = 18.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            Text(
                text = stringResource(R.string.gitignore_desc),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )

            MonochromeCard(
                contentPadding = PaddingValues(18.dp),
            ) {
                Column(verticalArrangement = Arrangement.spacedBy(14.dp)) {
                    VaultMaintenanceEngine.OBSIDIAN_GITIGNORE_PRESETS.forEachIndexed { idx, preset ->
                        if (idx > 0) {
                            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                        }
                        val checked = preset.pattern in activeSet
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Column(
                                modifier = Modifier.weight(1f),
                                verticalArrangement = Arrangement.spacedBy(2.dp),
                            ) {
                                Text(
                                    text = stringResource(gitignorePresetTitleRes(preset.id)),
                                    style = MaterialTheme.typography.titleMedium,
                                )
                                Text(
                                    text = preset.pattern,
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                                Text(
                                    text = stringResource(gitignorePresetDescRes(preset.id)),
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                            Spacer(modifier = Modifier.width(12.dp))
                            Switch(
                                checked = checked,
                                enabled = !isUpdating,
                                onCheckedChange = { enabled ->
                                    feedback?.playToggle(enabled)
                                    onTogglePattern(preset.pattern, enabled)
                                },
                                modifier = Modifier.testTag("gitignore_preset_${preset.id}"),
                            )
                        }
                    }
                }
            }

            MonochromeCard(
                contentPadding = PaddingValues(18.dp),
            ) {
                Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    Text(
                        text = stringResource(R.string.gitignore_custom_title),
                        style = MaterialTheme.typography.titleMedium,
                    )
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        OutlinedTextField(
                            value = customInput,
                            onValueChange = { customInput = it },
                            label = { Text(stringResource(R.string.gitignore_custom_label)) },
                            placeholder = { Text(stringResource(R.string.gitignore_custom_placeholder)) },
                            singleLine = true,
                            enabled = !isUpdating,
                            shape = MaterialTheme.shapes.medium,
                            modifier = Modifier
                                .weight(1f)
                                .testTag("gitignore_custom_input"),
                        )
                        OutlinedButton(
                            onClick = {
                                val clean = customInput.trim()
                                if (clean.isNotEmpty()) {
                                    feedback?.play(FeedbackCue.ROCKER)
                                    onTogglePattern(clean, true)
                                    customInput = ""
                                }
                            },
                            enabled = !isUpdating && customInput.isNotBlank(),
                            shape = CircleShape,
                            modifier = Modifier
                                .heightIn(min = 50.dp)
                                .testTag("gitignore_add_button"),
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.Add,
                                contentDescription = stringResource(R.string.gitignore_add_icon),
                                modifier = Modifier.size(18.dp),
                            )
                        }
                    }

                    if (customPatterns.isNotEmpty()) {
                        FlowRow(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            customPatterns.forEach { pattern ->
                                InputChip(
                                    selected = true,
                                    enabled = !isUpdating,
                                    onClick = {
                                        feedback?.play(FeedbackCue.UNDO)
                                        onTogglePattern(pattern, false)
                                    },
                                    label = {
                                        Text(
                                            text = pattern,
                                            style = MaterialTheme.typography.labelSmall,
                                        )
                                    },
                                    trailingIcon = {
                                        Icon(
                                            imageVector = Icons.Rounded.Close,
                                            contentDescription = stringResource(R.string.gitignore_remove, pattern),
                                            modifier = Modifier.size(16.dp),
                                        )
                                    },
                                    shape = CircleShape,
                                )
                            }
                        }
                    } else {
                        Text(
                            text = stringResource(R.string.gitignore_no_custom),
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            }
        }
    }
}

private enum class PageLogFilter(@StringRes val labelRes: Int) {
    ALL(R.string.history_filter_all),
    SYNCED(R.string.history_filter_synced),
    CONFLICTS(R.string.history_filter_conflicts),
    ERRORS(R.string.history_filter_errors),
}

@Composable
fun SyncHistoryPage(
    logs: List<SyncLogEntity>,
    onClearLogs: () -> Unit,
    onBack: () -> Unit,
) {
    var selectedFilter by remember { mutableStateOf(PageLogFilter.ALL) }
    val feedback = LocalTapticSoundEngine.current

    val filtered = remember(logs, selectedFilter) {
        when (selectedFilter) {
            PageLogFilter.ALL -> logs

            PageLogFilter.SYNCED -> logs.filter {
                it.outcomeEnum == SyncOutcome.PULLED ||
                    it.outcomeEnum == SyncOutcome.PUSHED ||
                    it.outcomeEnum == SyncOutcome.ALREADY_UP_TO_DATE ||
                    it.outcomeEnum == SyncOutcome.CLONED
            }

            PageLogFilter.CONFLICTS -> logs.filter { it.outcomeEnum == SyncOutcome.CONFLICT_RESOLVED }

            PageLogFilter.ERRORS -> logs.filter { it.outcomeEnum == SyncOutcome.FAILED }
        }
    }

    SlideOverSubPageScaffold(
        title = stringResource(R.string.sync_history_title),
        subtitle = stringResource(R.string.history_subtitle),
        onBack = onBack,
        testTag = "page_sync_history",
        actions = {
            if (logs.isNotEmpty()) {
                IconButton(
                    onClick = onClearLogs,
                    modifier = Modifier
                        .size(48.dp)
                        .testTag("clear_logs_button"),
                ) {
                    Icon(Icons.Rounded.DeleteSweep, contentDescription = stringResource(R.string.history_clear_icon))
                }
            }
        },
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(horizontal = 20.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Spacer(modifier = Modifier.height(4.dp))
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                PageLogFilter.entries.forEach { filter ->
                    FilterChip(
                        selected = selectedFilter == filter,
                        onClick = {
                            feedback?.play(FeedbackCue.ROCKER)
                            selectedFilter = filter
                        },
                        label = { Text(stringResource(filter.labelRes)) },
                        shape = CircleShape,
                        modifier = Modifier.testTag("log_filter_${filter.name.lowercase()}"),
                    )
                }
            }

            if (filtered.isEmpty()) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .weight(1f),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.Center,
                ) {
                    Icon(
                        imageVector = Icons.Rounded.History,
                        contentDescription = null,
                        modifier = Modifier.size(38.dp),
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Spacer(modifier = Modifier.height(10.dp))
                    Text(
                        text = stringResource(R.string.history_no_events),
                        style = MaterialTheme.typography.titleMedium,
                    )
                    Spacer(modifier = Modifier.height(4.dp))
                    Text(
                        text = stringResource(R.string.history_empty_hint),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            } else {
                LazyColumn(
                    modifier = Modifier
                        .fillMaxWidth()
                        .weight(1f),
                    contentPadding = PaddingValues(bottom = 24.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    items(filtered, key = { it.id }) { log ->
                        ExpandableSyncLogCard(log = log)
                    }
                }
            }
        }
    }
}

@Composable
internal fun ExpandableSyncLogCard(log: SyncLogEntity) {
    var expanded by remember { mutableStateOf(false) }
    val clipboard = LocalClipboardManager.current
    val feedback = LocalTapticSoundEngine.current

    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .clip(MaterialTheme.shapes.large)
            .clickable {
                feedback?.play(FeedbackCue.ROCKER)
                expanded = !expanded
            }
            .testTag("sync_log_card_${log.id}"),
        shape = MaterialTheme.shapes.large,
        color = MaterialTheme.colorScheme.surfaceContainer,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
    ) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                SemanticStatePill(
                    label = log.outcomeEnum.name.replace('_', ' '),
                    tone = log.outcomeEnum.toTone(),
                )
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    Text(
                        text = stringResource(R.string.history_duration, log.durationMs),
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Icon(
                        imageVector = if (expanded) Icons.Rounded.ExpandLess else Icons.Rounded.ExpandMore,
                        contentDescription = stringResource(if (expanded) R.string.history_collapse_icon else R.string.history_expand_icon),
                    )
                }
            }

            Text(
                text = log.summary,
                style = MaterialTheme.typography.titleMedium,
            )

            Text(
                text = "${log.trigger} · ${DateFormat.getDateTimeInstance(DateFormat.SHORT, DateFormat.SHORT).format(Date(log.timestamp))}",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )

            if (log.conflictFiles.isNotEmpty()) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(MaterialTheme.shapes.medium)
                        .background(ObsyncTheme.semantic.warningContainer)
                        .padding(10.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    Text(
                        text = stringResource(R.string.history_conflict_copies),
                        style = MaterialTheme.typography.labelMedium,
                        color = ObsyncTheme.semantic.warning,
                    )
                    log.conflictFiles.forEach { path ->
                        Text(
                            text = path,
                            style = MaterialTheme.typography.labelSmall,
                            color = ObsyncTheme.semantic.warning,
                        )
                    }
                }
            }

            AnimatedVisibility(visible = expanded && log.rawOutput.isNotBlank()) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(MaterialTheme.shapes.medium)
                        .background(MaterialTheme.colorScheme.surfaceContainerHighest)
                        .padding(12.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            text = stringResource(R.string.history_git_output),
                            style = MaterialTheme.typography.labelMedium,
                        )
                        TextButton(
                            onClick = {
                                feedback?.play(FeedbackCue.ROCKER)
                                clipboard.setText(AnnotatedString(log.rawOutput))
                            },
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.ContentCopy,
                                contentDescription = stringResource(R.string.history_copy_raw_icon),
                                modifier = Modifier.size(16.dp),
                            )
                            Spacer(modifier = Modifier.width(4.dp))
                            Text(stringResource(R.string.common_copy))
                        }
                    }
                    Text(
                        text = log.rawOutput,
                        style = MaterialTheme.typography.labelSmall,
                    )
                }
            }
        }
    }
}

@Composable
fun GitHubAuthRenewalPage(
    uiState: ObsyncUiState,
    onSignInWithGitHub: () -> Unit,
    onSignInWithPat: (String) -> Unit,
    onSignOut: () -> Unit,
    onOpenGitHubRepoPicker: () -> Unit,
    onDone: () -> Unit,
    onBack: () -> Unit,
) {
    var showPatInput by rememberSaveable { mutableStateOf(!DistributionConfig.isOAuthEnabled) }
    var patToken by rememberSaveable { mutableStateOf("") }
    val settings = uiState.settings
    val authState = uiState.githubAuth
    val isSignedInValid = settings.isSignedIn && uiState.isGitHubAuthValid
    val isExpiredSession = settings.isSignedIn &&
        !uiState.isGitHubAuthValid &&
        settings.authMethod == AuthMethod.OAUTH
    val feedback = LocalTapticSoundEngine.current

    val bottomBackdropBrush = remember {
        Brush.verticalGradient(
            colors = listOf(
                HeroCanvasBlack.copy(alpha = 0f),
                HeroCanvasBlack.copy(alpha = 0.88f),
                HeroCanvasBlack,
            ),
        )
    }

    SlideOverDragSurface(
        onBack = onBack,
        testTag = "page_github_renewal",
    ) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(HeroCanvasBlack),
            contentAlignment = Alignment.TopCenter,
        ) {
            SubtleDotMatrixBackground(
                dotColor = MaterialTheme.colorScheme.onBackground,
                modifier = Modifier.fillMaxSize(),
            )

            Column(
                modifier = Modifier
                    .widthIn(max = 560.dp)
                    .fillMaxSize()
                    .windowInsetsPadding(
                        WindowInsets.safeDrawing.only(WindowInsetsSides.Top + WindowInsetsSides.Horizontal),
                    ),
            ) {
                // Setup-style top header with status progress bar & back button
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(top = 12.dp),
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 24.dp),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Box(
                            modifier = Modifier
                                .weight(1f)
                                .height(4.dp)
                                .clip(CircleShape)
                                .background(MaterialTheme.colorScheme.primary),
                        )
                        Box(
                            modifier = Modifier
                                .weight(1f)
                                .height(4.dp)
                                .clip(CircleShape)
                                .background(
                                    if (isSignedInValid) {
                                        MaterialTheme.colorScheme.primary
                                    } else {
                                        MaterialTheme.colorScheme.surfaceContainerHighest
                                    },
                                ),
                        )
                    }

                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(48.dp)
                            .padding(horizontal = 12.dp),
                        contentAlignment = Alignment.CenterStart,
                    ) {
                        IconButton(
                            onClick = onBack,
                            modifier = Modifier
                                .size(48.dp)
                                .testTag("page_github_renewal_back_button"),
                        ) {
                            Icon(
                                imageVector = Icons.AutoMirrored.Rounded.ArrowBack,
                                contentDescription = stringResource(R.string.common_back),
                                tint = MaterialTheme.colorScheme.onBackground,
                            )
                        }
                    }
                }

                Column(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxWidth()
                        .verticalScroll(rememberScrollState())
                        .padding(horizontal = 24.dp)
                        .padding(bottom = 20.dp),
                    horizontalAlignment = Alignment.Start,
                    verticalArrangement = Arrangement.spacedBy(16.dp),
                ) {
                    Column(
                        modifier = Modifier.fillMaxWidth(),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Text(
                            text = stringResource(
                                if (isSignedInValid) R.string.renewal_title_renewed else R.string.renewal_title,
                            ),
                            style = MaterialTheme.typography.displaySmall,
                            color = MaterialTheme.colorScheme.onBackground,
                            modifier = Modifier.testTag("github_renewal_title"),
                        )
                        val repoName = uiState.activeVault?.repoFullName.orEmpty()
                        Text(
                            text = when {
                                isSignedInValid && repoName.isNotBlank() ->
                                    stringResource(R.string.renewal_subtitle_renewed, repoName)

                                isSignedInValid ->
                                    stringResource(R.string.renewal_subtitle_connected)

                                repoName.isNotBlank() ->
                                    stringResource(R.string.renewal_subtitle_reauthorize, repoName)

                                else ->
                                    stringResource(R.string.renewal_subtitle_restore)
                            },
                            style = MaterialTheme.typography.bodyLarge,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }

                    Spacer(modifier = Modifier.height(4.dp))

                    ConnectGitHubStepContent(
                        uiState = uiState,
                        showPatInput = showPatInput,
                        patToken = patToken,
                        onPatTokenChange = { patToken = it },
                        onSignInWithGitHub = onSignInWithGitHub,
                        onSignInWithPat = onSignInWithPat,
                        onSignOut = {
                            showPatInput = !DistributionConfig.isOAuthEnabled
                            onSignOut()
                        },
                    )

                    if (isSignedInValid && uiState.activeVault != null) {
                        Surface(
                            modifier = Modifier.fillMaxWidth(),
                            shape = MaterialTheme.shapes.large,
                            color = MaterialTheme.colorScheme.surfaceContainerLow,
                            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                        ) {
                            Column(
                                modifier = Modifier.padding(18.dp),
                                verticalArrangement = Arrangement.spacedBy(10.dp),
                            ) {
                                Text(
                                    text = stringResource(R.string.renewal_linked),
                                    style = MaterialTheme.typography.titleMedium,
                                )
                                Text(
                                    text = uiState.activeVault.repoFullName,
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                                if (settings.authMethod == AuthMethod.OAUTH) {
                                    OutlinedButton(
                                        onClick = {
                                            feedback?.play(FeedbackCue.ROCKER)
                                            onOpenGitHubRepoPicker()
                                        },
                                        shape = CircleShape,
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .heightIn(min = 48.dp)
                                            .testTag("renewal_manage_repo_access_button"),
                                    ) {
                                        Icon(
                                            imageVector = Icons.Rounded.OpenInBrowser,
                                            contentDescription = null,
                                            modifier = Modifier.size(18.dp),
                                        )
                                        Spacer(modifier = Modifier.width(8.dp))
                                        Text(stringResource(R.string.renewal_check_access))
                                    }
                                }
                            }
                        }
                    }
                }

                // Bottom setup-style CTA bar
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(bottomBackdropBrush)
                        .navigationBarsPadding()
                        .imePadding()
                        .padding(horizontal = 24.dp, vertical = 18.dp),
                    verticalArrangement = Arrangement.spacedBy(14.dp),
                ) {
                    if (isSignedInValid) {
                        Button(
                            onClick = {
                                feedback?.play(FeedbackCue.ROCKER)
                                onDone()
                            },
                            shape = CircleShape,
                            modifier = Modifier
                                .fillMaxWidth()
                                .heightIn(min = 60.dp)
                                .testTag("renewal_done_button"),
                        ) {
                            Text(
                                text = stringResource(R.string.common_done),
                                style = MaterialTheme.typography.titleMedium,
                            )
                        }
                    } else if (DistributionConfig.isOAuthEnabled) {
                        OutlinedButton(
                            onClick = {
                                feedback?.play(if (showPatInput) FeedbackCue.UNDO else FeedbackCue.ROCKER)
                                showPatInput = !showPatInput
                            },
                            enabled = !authState.isBusy && !uiState.isValidatingPat,
                            shape = CircleShape,
                            modifier = Modifier
                                .fillMaxWidth()
                                .heightIn(min = 60.dp)
                                .testTag("renewal_use_pat_button"),
                        ) {
                            Text(
                                text = stringResource(if (showPatInput) R.string.renewal_hide_pat else R.string.renewal_use_pat),
                                style = MaterialTheme.typography.titleMedium,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }

                        val isBusyAuth = authState.isAuthenticating
                        val primaryLabel = stringResource(
                            when {
                                isBusyAuth && isExpiredSession -> R.string.onboarding_refreshing
                                isBusyAuth -> R.string.onboarding_connecting
                                isExpiredSession -> R.string.onboarding_refresh_session
                                else -> R.string.onboarding_continue_github
                            },
                        )
                        Button(
                            onClick = {
                                if (!isBusyAuth) {
                                    feedback?.play(FeedbackCue.ROCKER)
                                    onSignInWithGitHub()
                                }
                            },
                            enabled = isBusyAuth || !authState.isBusy,
                            shape = CircleShape,
                            modifier = Modifier
                                .fillMaxWidth()
                                .heightIn(min = 60.dp)
                                .testTag("renewal_primary_cta_button"),
                        ) {
                            if (isBusyAuth) {
                                CircularProgressIndicator(
                                    modifier = Modifier.size(20.dp),
                                    strokeWidth = 2.2.dp,
                                    color = MaterialTheme.colorScheme.onPrimary,
                                )
                                Spacer(modifier = Modifier.width(10.dp))
                            } else {
                                Icon(
                                    painter = painterResource(R.drawable.ic_github),
                                    contentDescription = null,
                                    modifier = Modifier.size(20.dp),
                                )
                                Spacer(modifier = Modifier.width(10.dp))
                            }
                            Text(
                                text = primaryLabel,
                                style = MaterialTheme.typography.titleMedium,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                }
            }
        }
    }
}

private fun gitignorePresetTitleRes(id: String): Int = when (id) {
    "workspace_mobile" -> R.string.gitignore_preset_workspace_mobile_title
    "workspace_desktop" -> R.string.gitignore_preset_workspace_desktop_title
    "obsidian_cache" -> R.string.gitignore_preset_obsidian_cache_title
    "obsidian_trash" -> R.string.gitignore_preset_obsidian_trash_title
    "ds_store" -> R.string.gitignore_preset_ds_store_title
    else -> R.string.gitignore_custom_label
}

private fun gitignorePresetDescRes(id: String): Int = when (id) {
    "workspace_mobile" -> R.string.gitignore_preset_workspace_mobile_desc
    "workspace_desktop" -> R.string.gitignore_preset_workspace_desktop_desc
    "obsidian_cache" -> R.string.gitignore_preset_obsidian_cache_desc
    "obsidian_trash" -> R.string.gitignore_preset_obsidian_trash_desc
    "ds_store" -> R.string.gitignore_preset_ds_store_desc
    else -> R.string.gitignore_custom_label
}

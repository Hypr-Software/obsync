package com.hypr.obsync.ui.screens

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.BugReport
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material.icons.rounded.Lightbulb
import androidx.compose.material.icons.rounded.Smartphone
import androidx.compose.material3.Button
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.hypr.obsync.R
import com.hypr.obsync.data.feedback.FeedbackDiagnostics
import com.hypr.obsync.data.feedback.FeedbackDiagnosticsCollector
import com.hypr.obsync.data.feedback.FeedbackFieldError
import com.hypr.obsync.data.feedback.FeedbackType
import com.hypr.obsync.data.feedback.FeedbackValidator
import com.hypr.obsync.feedback.FeedbackCue
import com.hypr.obsync.feedback.LocalTapticSoundEngine
import com.hypr.obsync.ui.FeedbackDraftState
import com.hypr.obsync.ui.components.FeedbackTone
import com.hypr.obsync.ui.components.FoldSendButton
import com.hypr.obsync.ui.components.InlineFeedbackBanner
import com.hypr.obsync.ui.components.MonochromeCard
import com.hypr.obsync.ui.components.SlideOverDragSurface
import com.hypr.obsync.ui.theme.HeroCanvasBlack

private val FeedbackButtonHeight = 60.dp

@Composable
fun FeedbackScreen(
    type: FeedbackType,
    draft: FeedbackDraftState,
    onTitleChange: (String) -> Unit,
    onDescriptionChange: (String) -> Unit,
    onIncludeDiagnosticsChange: (Boolean) -> Unit,
    onSubmit: suspend () -> Boolean,
    onClearError: () -> Unit,
    onSuccessComplete: () -> Unit,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val feedback = LocalTapticSoundEngine.current
    val diagnostics = remember { FeedbackDiagnosticsCollector.collect() }

    var currentStep by rememberSaveable(type) { mutableIntStateOf(0) }
    var showValidationErrors by rememberSaveable(type) { mutableStateOf(false) }
    var sendResetSignal by remember { mutableIntStateOf(0) }

    val validation = remember(draft.title, draft.description) {
        FeedbackValidator.validate(draft.title, draft.description)
    }

    val handleBack: () -> Unit = {
        feedback?.play(FeedbackCue.UNDO)
        if (currentStep > 0) {
            currentStep = 0
        } else {
            onBack()
        }
    }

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
        onBack = handleBack,
        testTag = if (type == FeedbackType.BUG) "page_report_bug" else "page_suggest_feature",
        enableSwipeDismiss = currentStep == 0,
    ) {
        Box(
            modifier = modifier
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
                FeedbackStepperBar(
                    currentStep = currentStep,
                    totalSteps = 2,
                    onBackClick = handleBack,
                )

                AnimatedContent(
                    targetState = currentStep,
                    transitionSpec = {
                        val forward = targetState > initialState
                        val slideSpec = spring<androidx.compose.ui.unit.IntOffset>(
                            dampingRatio = Spring.DampingRatioNoBouncy,
                            stiffness = Spring.StiffnessMediumLow,
                        )
                        (slideInHorizontally(slideSpec) { if (forward) it else -it } + fadeIn(tween(180))) togetherWith
                            (slideOutHorizontally(slideSpec) { if (forward) -it else it } + fadeOut(tween(140)))
                    },
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxWidth(),
                    label = "feedback_step_transition",
                ) { step ->
                    Column(
                        modifier = Modifier
                            .fillMaxSize()
                            .verticalScroll(rememberScrollState())
                            .padding(horizontal = 24.dp)
                            .padding(bottom = 24.dp),
                        horizontalAlignment = Alignment.Start,
                    ) {
                        FeedbackStepHeader(
                            type = type,
                            step = step,
                        )

                        Spacer(modifier = Modifier.height(24.dp))

                        if (step == 0) {
                            FeedbackWriteStep(
                                type = type,
                                title = draft.title,
                                description = draft.description,
                                titleError = if (showValidationErrors) validation.titleError else null,
                                descriptionError = if (showValidationErrors) validation.descriptionError else null,
                                onTitleChange = {
                                    if (draft.errorMessage.isNotBlank()) onClearError()
                                    onTitleChange(it)
                                },
                                onDescriptionChange = {
                                    if (draft.errorMessage.isNotBlank()) onClearError()
                                    onDescriptionChange(it)
                                },
                            )
                        } else {
                            FeedbackReviewStep(
                                type = type,
                                title = draft.title.trim(),
                                description = draft.description.trim(),
                                includeDiagnostics = draft.includeDiagnostics,
                                diagnostics = diagnostics,
                                errorMessage = draft.errorMessage,
                                onIncludeDiagnosticsChange = {
                                    feedback?.playToggle(it)
                                    onIncludeDiagnosticsChange(it)
                                },
                                onEditClick = {
                                    feedback?.play(FeedbackCue.UNDO)
                                    currentStep = 0
                                },
                                onDismissError = {
                                    onClearError()
                                    sendResetSignal++
                                },
                            )
                        }
                    }
                }

                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(bottomBackdropBrush)
                        .navigationBarsPadding()
                        .imePadding()
                        .padding(horizontal = 24.dp, vertical = 18.dp),
                ) {
                    if (currentStep == 0) {
                        Button(
                            onClick = {
                                if (validation.isValid) {
                                    feedback?.play(FeedbackCue.ROCKER)
                                    showValidationErrors = false
                                    onClearError()
                                    currentStep = 1
                                } else {
                                    showValidationErrors = true
                                    feedback?.play(FeedbackCue.SHAKE)
                                }
                            },
                            shape = CircleShape,
                            modifier = Modifier
                                .fillMaxWidth()
                                .heightIn(min = FeedbackButtonHeight)
                                .testTag("feedback_continue_button"),
                        ) {
                            Text(
                                text = stringResource(R.string.common_continue),
                                style = MaterialTheme.typography.titleMedium,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    } else {
                        FoldSendButton(
                            onSend = {
                                feedback?.play(FeedbackCue.ROCKER)
                                onSubmit()
                            },
                            label = stringResource(
                                if (type == FeedbackType.BUG) R.string.feedback_send_bug else R.string.feedback_send_feature,
                            ),
                            pendingLabel = stringResource(R.string.feedback_sending),
                            successLabel = stringResource(R.string.feedback_sent),
                            retryLabel = stringResource(R.string.feedback_try_again),
                            height = FeedbackButtonHeight,
                            radius = 30.dp,
                            resetSignal = sendResetSignal,
                            onSuccessFinished = {
                                feedback?.play(FeedbackCue.SEAL)
                                onSuccessComplete()
                            },
                            onError = {
                                feedback?.play(FeedbackCue.SHAKE)
                            },
                            testTag = "feedback_submit_button",
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun FeedbackStepperBar(
    currentStep: Int,
    totalSteps: Int,
    onBackClick: () -> Unit,
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(top = 12.dp),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 24.dp)
                .testTag("feedback_stepper_bars"),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            for (index in 0 until totalSteps) {
                val isFilled = index <= currentStep
                val barColor by animateColorAsState(
                    targetValue = if (isFilled) {
                        MaterialTheme.colorScheme.primary
                    } else {
                        MaterialTheme.colorScheme.surfaceContainerHighest
                    },
                    animationSpec = tween(durationMillis = 260),
                    label = "feedback_stepper_bar_$index",
                )
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .height(4.dp)
                        .clip(CircleShape)
                        .background(barColor),
                )
            }
        }

        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(48.dp)
                .padding(horizontal = 12.dp),
            contentAlignment = Alignment.CenterStart,
        ) {
            IconButton(
                onClick = onBackClick,
                modifier = Modifier
                    .size(48.dp)
                    .testTag("feedback_back_button"),
            ) {
                Icon(
                    imageVector = Icons.AutoMirrored.Rounded.ArrowBack,
                    contentDescription = stringResource(R.string.feedback_back_cd),
                    tint = MaterialTheme.colorScheme.onBackground,
                )
            }
        }
    }
}

@Composable
private fun FeedbackStepHeader(
    type: FeedbackType,
    step: Int,
) {
    val icon = if (type == FeedbackType.BUG) Icons.Rounded.BugReport else Icons.Rounded.Lightbulb
    val titleRes = when {
        step == 1 -> R.string.feedback_review_title
        type == FeedbackType.BUG -> R.string.feedback_bug_title
        else -> R.string.feedback_feature_title
    }
    val subtitleRes = when {
        step == 1 -> R.string.feedback_review_subtitle
        type == FeedbackType.BUG -> R.string.feedback_bug_subtitle
        else -> R.string.feedback_feature_subtitle
    }

    Column(
        modifier = Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        Surface(
            shape = CircleShape,
            color = MaterialTheme.colorScheme.surfaceContainerHigh,
            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
            modifier = Modifier.size(56.dp),
        ) {
            Box(contentAlignment = Alignment.Center) {
                Icon(
                    imageVector = icon,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.onSurface,
                    modifier = Modifier.size(28.dp),
                )
            }
        }

        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(
                text = stringResource(titleRes),
                style = MaterialTheme.typography.displaySmall,
                color = MaterialTheme.colorScheme.onBackground,
                modifier = Modifier.testTag("feedback_step_title"),
            )
            Text(
                text = stringResource(subtitleRes),
                style = MaterialTheme.typography.bodyLarge,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

@Composable
private fun FeedbackWriteStep(
    type: FeedbackType,
    title: String,
    description: String,
    titleError: FeedbackFieldError?,
    descriptionError: FeedbackFieldError?,
    onTitleChange: (String) -> Unit,
    onDescriptionChange: (String) -> Unit,
) {
    val titleLabel = stringResource(
        if (type == FeedbackType.BUG) R.string.feedback_bug_title_label else R.string.feedback_feature_title_label,
    )
    val titleHint = stringResource(
        if (type == FeedbackType.BUG) R.string.feedback_bug_title_hint else R.string.feedback_feature_title_hint,
    )
    val descLabel = stringResource(
        if (type == FeedbackType.BUG) R.string.feedback_bug_desc_label else R.string.feedback_feature_desc_label,
    )
    val descHint = stringResource(
        if (type == FeedbackType.BUG) R.string.feedback_bug_desc_hint else R.string.feedback_feature_desc_hint,
    )

    Column(
        modifier = Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(18.dp),
    ) {
        OutlinedTextField(
            value = title,
            onValueChange = { if (it.length <= FeedbackValidator.TITLE_MAX_LENGTH) onTitleChange(it) },
            label = { Text(titleLabel) },
            placeholder = { Text(titleHint) },
            singleLine = true,
            isError = titleError != null,
            supportingText = {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Text(
                        text = titleError?.let { stringResource(it.toStringRes()) }.orEmpty(),
                        modifier = Modifier.weight(1f),
                    )
                    Text(
                        text = stringResource(
                            R.string.feedback_char_count,
                            title.length,
                            FeedbackValidator.TITLE_MAX_LENGTH,
                        ),
                    )
                }
            },
            keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences),
            shape = MaterialTheme.shapes.medium,
            modifier = Modifier
                .fillMaxWidth()
                .testTag("feedback_title_input"),
        )

        OutlinedTextField(
            value = description,
            onValueChange = { if (it.length <= FeedbackValidator.DESCRIPTION_MAX_LENGTH) onDescriptionChange(it) },
            label = { Text(descLabel) },
            placeholder = { Text(descHint) },
            minLines = 6,
            maxLines = 12,
            isError = descriptionError != null,
            supportingText = {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Text(
                        text = descriptionError?.let { stringResource(it.toStringRes()) }.orEmpty(),
                        modifier = Modifier.weight(1f),
                    )
                    Text(
                        text = stringResource(
                            R.string.feedback_char_count,
                            description.length,
                            FeedbackValidator.DESCRIPTION_MAX_LENGTH,
                        ),
                    )
                }
            },
            keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences),
            shape = MaterialTheme.shapes.medium,
            modifier = Modifier
                .fillMaxWidth()
                .testTag("feedback_description_input"),
        )

        Text(
            text = stringResource(R.string.feedback_draft_saved_hint),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

@Composable
private fun FeedbackReviewStep(
    type: FeedbackType,
    title: String,
    description: String,
    includeDiagnostics: Boolean,
    diagnostics: FeedbackDiagnostics,
    errorMessage: String,
    onIncludeDiagnosticsChange: (Boolean) -> Unit,
    onEditClick: () -> Unit,
    onDismissError: () -> Unit,
) {
    Column(
        modifier = Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        if (errorMessage.isNotBlank()) {
            InlineFeedbackBanner(
                title = stringResource(R.string.feedback_error_title),
                message = errorMessage,
                tone = FeedbackTone.ERROR,
                iconContentDescription = stringResource(R.string.feedback_error_title),
                onDismiss = onDismissError,
                modifier = Modifier.testTag("feedback_error_banner"),
            )
        }

        MonochromeCard(
            modifier = Modifier.testTag("feedback_review_card"),
            contentPadding = PaddingValues(18.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = stringResource(
                        if (type == FeedbackType.BUG) R.string.feedback_badge_bug else R.string.feedback_badge_feature,
                    ),
                    style = MaterialTheme.typography.labelLarge,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    modifier = Modifier
                        .clip(CircleShape)
                        .clickable(role = Role.Button, onClick = onEditClick)
                        .padding(horizontal = 10.dp, vertical = 6.dp)
                        .testTag("feedback_edit_button"),
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Edit,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.size(16.dp),
                    )
                    Text(
                        text = stringResource(R.string.feedback_edit),
                        style = MaterialTheme.typography.labelLarge,
                        color = MaterialTheme.colorScheme.primary,
                    )
                }
            }

            Spacer(modifier = Modifier.height(10.dp))

            Text(
                text = title,
                style = MaterialTheme.typography.titleLarge.copy(fontWeight = FontWeight.SemiBold),
                color = MaterialTheme.colorScheme.onSurface,
            )

            Spacer(modifier = Modifier.height(8.dp))

            Text(
                text = description,
                style = MaterialTheme.typography.bodyLarge,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }

        MonochromeCard(
            modifier = Modifier.testTag("feedback_diagnostics_card"),
            contentPadding = PaddingValues(18.dp),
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
                        imageVector = Icons.Rounded.Smartphone,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.size(22.dp),
                    )
                    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        Text(
                            text = stringResource(R.string.feedback_diagnostics_title),
                            style = MaterialTheme.typography.titleMedium,
                        )
                        Text(
                            text = stringResource(R.string.feedback_diagnostics_desc),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
                Switch(
                    checked = includeDiagnostics,
                    onCheckedChange = onIncludeDiagnosticsChange,
                    modifier = Modifier.testTag("feedback_diagnostics_switch"),
                )
            }

            if (includeDiagnostics) {
                Spacer(modifier = Modifier.height(12.dp))
                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                Spacer(modifier = Modifier.height(12.dp))
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    DiagnosticRow(
                        label = stringResource(R.string.feedback_diag_app),
                        value = stringResource(
                            R.string.feedback_diag_app_value,
                            diagnostics.appVersion,
                            diagnostics.versionCode,
                        ),
                    )
                    DiagnosticRow(
                        label = stringResource(R.string.feedback_diag_os),
                        value = stringResource(
                            R.string.feedback_diag_os_value,
                            diagnostics.androidVersion,
                            diagnostics.apiLevel,
                        ),
                    )
                    DiagnosticRow(
                        label = stringResource(R.string.feedback_diag_device),
                        value = "${diagnostics.deviceManufacturer} ${diagnostics.deviceModel}".trim(),
                    )
                }
            }
        }
    }
}

@Composable
private fun DiagnosticRow(
    label: String,
    value: String,
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Text(
            text = value,
            style = MaterialTheme.typography.bodySmall.copy(fontWeight = FontWeight.Medium),
            color = MaterialTheme.colorScheme.onSurface,
        )
    }
}

private fun FeedbackFieldError.toStringRes(): Int = when (this) {
    FeedbackFieldError.TITLE_REQUIRED -> R.string.feedback_err_title_required
    FeedbackFieldError.TITLE_TOO_SHORT -> R.string.feedback_err_title_short
    FeedbackFieldError.TITLE_TOO_LONG -> R.string.feedback_err_title_long
    FeedbackFieldError.DESCRIPTION_REQUIRED -> R.string.feedback_err_desc_required
    FeedbackFieldError.DESCRIPTION_TOO_SHORT -> R.string.feedback_err_desc_short
    FeedbackFieldError.DESCRIPTION_TOO_LONG -> R.string.feedback_err_desc_long
}

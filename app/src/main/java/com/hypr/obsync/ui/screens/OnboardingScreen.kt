package com.hypr.obsync.ui.screens

import androidx.activity.compose.BackHandler
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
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
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.FolderOpen
import androidx.compose.material.icons.rounded.OpenInBrowser
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Canvas
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Paint
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.hypr.obsync.R
import com.hypr.obsync.config.DistributionConfig
import com.hypr.obsync.data.github.GitHubRepoDto
import com.hypr.obsync.data.prefs.AuthMethod
import com.hypr.obsync.feedback.FeedbackCue
import com.hypr.obsync.feedback.LocalTapticSoundEngine
import com.hypr.obsync.ui.ObsyncUiState
import com.hypr.obsync.ui.OnboardingStep
import com.hypr.obsync.ui.RepoValidationState
import com.hypr.obsync.ui.components.ConnectGitHubStepContent
import com.hypr.obsync.ui.components.LocationAndCloneStepContent
import com.hypr.obsync.ui.components.PermissionsChecklistStepContent
import com.hypr.obsync.ui.components.SelectRepoStepContent
import com.hypr.obsync.ui.components.SlideCommitButton
import com.hypr.obsync.ui.components.WelcomeStepContent
import com.hypr.obsync.ui.theme.HeroCanvasBlack
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.launch
import kotlin.math.hypot
import kotlin.math.roundToInt

@Composable
fun OnboardingScreen(
    uiState: ObsyncUiState,
    cloneOutcomeEvents: Flow<Boolean>,
    onSetStep: (OnboardingStep) -> Unit,
    onAdvanceStep: () -> Unit,
    onBackStep: () -> Unit,
    onRetryGitCheck: () -> Unit,
    onSignInWithGitHub: () -> Unit,
    onSignInWithPat: (String) -> Unit,
    onSignOut: () -> Unit,
    onOpenGitHubRepoPicker: () -> Unit,
    onRefreshRepos: () -> Unit,
    onSearchQueryChange: (String) -> Unit,
    onSelectRepo: (GitHubRepoDto) -> Unit,
    onRetryRepoValidation: (GitHubRepoDto) -> Unit,
    onRequestStorageAccess: () -> Unit,
    onRequestAccessibility: () -> Unit,
    onRequestBatteryOptimization: () -> Unit,
    onDismissPermissionFeedback: () -> Unit,
    onLaunchFolderPicker: () -> Unit,
    onConfirmAndClone: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val isCloning = uiState.cloneDraft.isCloning || uiState.cloneDraft.cloneSucceeded
    val isSignedInValid = uiState.settings.isSignedIn && uiState.isGitHubAuthValid
    val isRepoValid = uiState.repoValidation is RepoValidationState.Valid && !uiState.isLoadingRepos
    val hasStorage = uiState.systemStatus.hasAllFilesAccess
    val hasRequiredPermissions = uiState.systemStatus.allRequiredPermissionsGranted

    val maxAccessibleStep = when {
        !isSignedInValid -> OnboardingStep.CONNECT_GITHUB
        !isRepoValid -> OnboardingStep.SELECT_REPO
        !hasRequiredPermissions -> OnboardingStep.PERMISSIONS
        else -> OnboardingStep.LOCATION_AND_CLONE
    }
    val accessiblePageCount = maxAccessibleStep.index + 1

    val pagerState = rememberPagerState(
        initialPage = uiState.onboarding.currentStep.index.coerceIn(0, accessiblePageCount - 1),
        pageCount = { accessiblePageCount },
    )
    val coroutineScope = rememberCoroutineScope()

    var showPatInput by rememberSaveable { mutableStateOf(!DistributionConfig.isOAuthEnabled) }
    var patToken by rememberSaveable { mutableStateOf("") }

    LaunchedEffect(uiState.onboarding.currentStep, accessiblePageCount) {
        val target = uiState.onboarding.currentStep.index.coerceIn(0, accessiblePageCount - 1)
        if (pagerState.currentPage != target && !pagerState.isScrollInProgress) {
            pagerState.animateScrollToPage(target)
        }
    }

    LaunchedEffect(pagerState) {
        snapshotFlow { pagerState.settledPage }
            .distinctUntilChanged()
            .collect { page ->
                OnboardingStep.entries.getOrNull(page)?.let { settledStep ->
                    if (settledStep != uiState.onboarding.currentStep) {
                        onSetStep(settledStep)
                    }
                }
            }
    }

    val visibleStep = OnboardingStep.entries.getOrElse(pagerState.currentPage) {
        uiState.onboarding.currentStep
    }

    BackHandler(enabled = visibleStep != OnboardingStep.WELCOME && !isCloning) {
        val prevIndex = (pagerState.currentPage - 1).coerceAtLeast(0)
        coroutineScope.launch { pagerState.animateScrollToPage(prevIndex) }
        onBackStep()
    }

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
            OnboardingStepperBar(
                currentStep = visibleStep,
                canGoBack = visibleStep != OnboardingStep.WELCOME && !isCloning,
                onBackClick = {
                    val prevIndex = (pagerState.currentPage - 1).coerceAtLeast(0)
                    coroutineScope.launch { pagerState.animateScrollToPage(prevIndex) }
                    onBackStep()
                },
            )

            HorizontalPager(
                state = pagerState,
                userScrollEnabled = !isCloning,
                beyondViewportPageCount = 1,
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth()
                    .testTag("onboarding_horizontal_pager"),
            ) { pageIndex ->
                val step = OnboardingStep.entries[pageIndex]
                Column(
                    modifier = Modifier
                        .fillMaxSize()
                        .verticalScroll(rememberScrollState())
                        .padding(horizontal = 24.dp)
                        .padding(bottom = 20.dp),
                    horizontalAlignment = Alignment.Start,
                ) {
                    OnboardingHeader(currentStep = step)
                    Spacer(
                        modifier = Modifier.height(
                            if (step == OnboardingStep.WELCOME) 6.dp else 22.dp,
                        ),
                    )

                    when (step) {
                        OnboardingStep.WELCOME -> WelcomeStepContent(
                            uiState = uiState,
                            onRetryGitCheck = onRetryGitCheck,
                        )

                        OnboardingStep.CONNECT_GITHUB -> ConnectGitHubStepContent(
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

                        OnboardingStep.SELECT_REPO -> SelectRepoStepContent(
                            uiState = uiState,
                            onSearchQueryChange = onSearchQueryChange,
                            onSelectRepo = onSelectRepo,
                            onRetryRepoValidation = onRetryRepoValidation,
                            onSignInWithGitHub = onSignInWithGitHub,
                            onRefreshRepos = onRefreshRepos,
                            onOpenGitHubRepoPicker = onOpenGitHubRepoPicker,
                            onSignOut = {
                                showPatInput = !DistributionConfig.isOAuthEnabled
                                onSignOut()
                            },
                        )

                        OnboardingStep.PERMISSIONS -> PermissionsChecklistStepContent(
                            uiState = uiState,
                            onRequestStorageAccess = onRequestStorageAccess,
                            onRequestAccessibility = onRequestAccessibility,
                            onRequestBatteryOptimization = onRequestBatteryOptimization,
                            onDismissPermissionFeedback = onDismissPermissionFeedback,
                        )

                        OnboardingStep.LOCATION_AND_CLONE -> LocationAndCloneStepContent(
                            uiState = uiState,
                            onRetryGitCheck = onRetryGitCheck,
                            onSelectFolder = {
                                if (hasStorage) onLaunchFolderPicker() else onRequestStorageAccess()
                            },
                            onSignInWithGitHub = onSignInWithGitHub,
                        )
                    }
                }
            }

            OnboardingBottomCta(
                visibleStep = visibleStep,
                uiState = uiState,
                cloneOutcomeEvents = cloneOutcomeEvents,
                showPatInput = showPatInput,
                onTogglePatInput = { showPatInput = !showPatInput },
                onAdvanceStep = {
                    val nextIndex = (pagerState.currentPage + 1).coerceAtMost(accessiblePageCount - 1)
                    coroutineScope.launch { pagerState.animateScrollToPage(nextIndex) }
                    onAdvanceStep()
                },
                onSignInWithGitHub = onSignInWithGitHub,
                onOpenGitHubRepoPicker = onOpenGitHubRepoPicker,
                onRefreshRepos = onRefreshRepos,
                onRequestStorageAccess = onRequestStorageAccess,
                onLaunchFolderPicker = onLaunchFolderPicker,
                onConfirmAndClone = onConfirmAndClone,
            )
        }
    }
}

@Composable
internal fun SubtleDotMatrixBackground(
    dotColor: Color,
    modifier: Modifier = Modifier,
) {
    Box(
        modifier = modifier.drawWithCache {
            val widthPx = size.width.roundToInt().coerceAtLeast(1)
            val heightPx = size.height.roundToInt().coerceAtLeast(1)
            val bitmap = ImageBitmap(widthPx, heightPx)
            val canvas = Canvas(bitmap)
            val paint = Paint()

            val spacing = 22.dp.toPx()
            val radius = 1.15.dp.toPx()
            val centerX = size.width / 2f
            val centerY = size.height * 0.44f
            val maxDist = hypot(centerX, size.height * 0.6f).coerceAtLeast(1f)

            var y = spacing / 2f
            while (y < size.height) {
                var x = spacing / 2f
                while (x < size.width) {
                    val dist = hypot(x - centerX, y - centerY)
                    val radialFade = (1f - (dist / maxDist)).coerceIn(0f, 1f)
                    val alpha = 0.085f * radialFade
                    if (alpha > 0.004f) {
                        paint.color = dotColor.copy(alpha = alpha)
                        canvas.drawCircle(Offset(x, y), radius, paint)
                    }
                    x += spacing
                }
                y += spacing
            }

            onDrawBehind {
                drawImage(bitmap)
            }
        },
    )
}

@Composable
private fun OnboardingStepperBar(
    currentStep: OnboardingStep,
    canGoBack: Boolean,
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
                .testTag("onboarding_stepper_bars"),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            OnboardingStep.entries.forEach { step ->
                val isFilled = step.index <= currentStep.index
                val barColor by animateColorAsState(
                    targetValue = if (isFilled) {
                        MaterialTheme.colorScheme.primary
                    } else {
                        MaterialTheme.colorScheme.surfaceContainerHighest
                    },
                    animationSpec = tween(durationMillis = 260),
                    label = "stepper_bar_${step.index}",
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
            if (canGoBack) {
                IconButton(
                    onClick = onBackClick,
                    modifier = Modifier
                        .size(48.dp)
                        .testTag("onboarding_back_button"),
                ) {
                    Icon(
                        imageVector = Icons.AutoMirrored.Rounded.ArrowBack,
                        contentDescription = stringResource(R.string.onboarding_previous_step),
                        tint = MaterialTheme.colorScheme.onBackground,
                    )
                }
            }
        }
    }
}

@Composable
private fun OnboardingHeader(
    currentStep: OnboardingStep,
    modifier: Modifier = Modifier,
) {
    val (titleRes, subtitleRes) = when (currentStep) {
        OnboardingStep.WELCOME ->
            R.string.onboarding_welcome_title to null

        OnboardingStep.CONNECT_GITHUB ->
            R.string.onboarding_github_title to R.string.onboarding_github_subtitle

        OnboardingStep.SELECT_REPO ->
            R.string.onboarding_repo_title to R.string.onboarding_repo_subtitle

        OnboardingStep.PERMISSIONS ->
            R.string.onboarding_permissions_title to R.string.onboarding_permissions_subtitle

        OnboardingStep.LOCATION_AND_CLONE ->
            R.string.onboarding_location_title to R.string.onboarding_location_subtitle
    }

    Column(
        modifier = modifier.fillMaxWidth(),
        horizontalAlignment = Alignment.Start,
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        val titleStyle = if (currentStep == OnboardingStep.WELCOME) {
            MaterialTheme.typography.displaySmall.copy(
                fontSize = 40.sp,
                lineHeight = 46.sp,
                letterSpacing = (-1.0).sp,
            )
        } else {
            MaterialTheme.typography.displaySmall
        }
        Text(
            text = stringResource(titleRes),
            style = titleStyle,
            color = MaterialTheme.colorScheme.onBackground,
            modifier = Modifier.testTag("onboarding_step_title"),
        )
        subtitleRes?.let { resId ->
            Text(
                text = stringResource(resId),
                style = MaterialTheme.typography.bodyLarge,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

@Composable
private fun OnboardingBottomCta(
    visibleStep: OnboardingStep,
    uiState: ObsyncUiState,
    cloneOutcomeEvents: Flow<Boolean>,
    showPatInput: Boolean,
    onTogglePatInput: () -> Unit,
    onAdvanceStep: () -> Unit,
    onSignInWithGitHub: () -> Unit,
    onOpenGitHubRepoPicker: () -> Unit,
    onRefreshRepos: () -> Unit,
    onRequestStorageAccess: () -> Unit,
    onLaunchFolderPicker: () -> Unit,
    onConfirmAndClone: () -> Unit,
) {
    val settings = uiState.settings
    val authState = uiState.githubAuth
    val draft = uiState.cloneDraft
    val status = uiState.systemStatus

    val isSignedInValid = settings.isSignedIn && uiState.isGitHubAuthValid
    val isExpiredSession = settings.isSignedIn &&
        !uiState.isGitHubAuthValid &&
        settings.authMethod == AuthMethod.OAUTH

    val bottomBackdropBrush = remember {
        Brush.verticalGradient(
            colors = listOf(
                HeroCanvasBlack.copy(alpha = 0f),
                HeroCanvasBlack.copy(alpha = 0.88f),
                HeroCanvasBlack,
            ),
        )
    }

    val feedback = LocalTapticSoundEngine.current

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .background(bottomBackdropBrush)
            .navigationBarsPadding()
            .imePadding()
            .padding(horizontal = 24.dp, vertical = 18.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        when (visibleStep) {
            OnboardingStep.WELCOME -> {
                PrimaryPillButton(
                    label = stringResource(R.string.onboarding_get_started),
                    enabled = true,
                    isLoading = false,
                    onClick = onAdvanceStep,
                )
            }

            OnboardingStep.CONNECT_GITHUB -> {
                if (isSignedInValid) {
                    PrimaryPillButton(
                        label = stringResource(R.string.common_continue),
                        enabled = true,
                        isLoading = false,
                        onClick = onAdvanceStep,
                    )
                } else if (DistributionConfig.isOAuthEnabled) {
                    OutlinedButton(
                        onClick = {
                            feedback?.play(if (showPatInput) FeedbackCue.UNDO else FeedbackCue.ROCKER)
                            onTogglePatInput()
                        },
                        enabled = !authState.isBusy && !uiState.isValidatingPat,
                        shape = CircleShape,
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(min = OnboardingButtonHeight)
                            .testTag("onboarding_use_pat_button"),
                    ) {
                        Text(
                            text = stringResource(if (showPatInput) R.string.onboarding_hide_pat else R.string.onboarding_use_pat),
                            style = MaterialTheme.typography.titleMedium,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }

                    val isBusyAuth = authState.isAuthenticating
                    val primaryLabel = when {
                        isBusyAuth && isExpiredSession -> stringResource(R.string.onboarding_refreshing)
                        isBusyAuth -> stringResource(R.string.onboarding_connecting)
                        isExpiredSession -> stringResource(R.string.onboarding_refresh_session)
                        else -> stringResource(R.string.onboarding_continue_github)
                    }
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
                            .heightIn(min = OnboardingButtonHeight)
                            .testTag("onboarding_primary_cta_button"),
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

            OnboardingStep.SELECT_REPO -> {
                when {
                    uiState.installationState.needsGitHubInstallation -> {
                        Button(
                            onClick = {
                                feedback?.play(FeedbackCue.ROCKER)
                                onOpenGitHubRepoPicker()
                            },
                            enabled = !uiState.isLoadingRepos,
                            shape = CircleShape,
                            modifier = Modifier
                                .fillMaxWidth()
                                .heightIn(min = OnboardingButtonHeight)
                                .testTag("onboarding_primary_cta_button"),
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.OpenInBrowser,
                                contentDescription = null,
                                modifier = Modifier.size(18.dp),
                            )
                            Spacer(modifier = Modifier.width(8.dp))
                            Text(
                                text = stringResource(R.string.onboarding_select_repo),
                                style = MaterialTheme.typography.titleMedium,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }

                    uiState.installationState.isOAuthAppMisconfigured ||
                        (uiState.repoErrorMessage.isNotBlank() && uiState.repositories.isEmpty()) -> {
                        Button(
                            onClick = {
                                feedback?.play(FeedbackCue.ROCKER)
                                onRefreshRepos()
                            },
                            enabled = !uiState.isLoadingRepos,
                            shape = CircleShape,
                            modifier = Modifier
                                .fillMaxWidth()
                                .heightIn(min = OnboardingButtonHeight)
                                .testTag("onboarding_primary_cta_button"),
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.Refresh,
                                contentDescription = null,
                                modifier = Modifier.size(18.dp),
                            )
                            Spacer(modifier = Modifier.width(8.dp))
                            Text(
                                text = stringResource(
                                    if (uiState.installationState.isOAuthAppMisconfigured) {
                                        R.string.onboarding_retry_repo_check
                                    } else {
                                        R.string.onboarding_retry_loading
                                    },
                                ),
                                style = MaterialTheme.typography.titleMedium,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }

                    else -> {
                        if (settings.authMethod == AuthMethod.OAUTH && uiState.repositories.isNotEmpty()) {
                            OutlinedButton(
                                onClick = {
                                    feedback?.play(FeedbackCue.ROCKER)
                                    onOpenGitHubRepoPicker()
                                },
                                enabled = !uiState.isLoadingRepos,
                                shape = CircleShape,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .heightIn(min = OnboardingButtonHeight)
                                    .testTag("onboarding_change_repo_github_button"),
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.Settings,
                                    contentDescription = null,
                                    modifier = Modifier.size(18.dp),
                                )
                                Spacer(modifier = Modifier.width(8.dp))
                                Text(
                                    text = stringResource(R.string.onboarding_select_another),
                                    style = MaterialTheme.typography.titleMedium,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                        }
                        PrimaryPillButton(
                            label = stringResource(R.string.common_continue),
                            enabled = uiState.repoValidation is RepoValidationState.Valid && !uiState.isLoadingRepos,
                            isLoading = false,
                            onClick = onAdvanceStep,
                        )
                    }
                }
            }

            OnboardingStep.PERMISSIONS -> {
                val label = when {
                    !status.hasAllFilesAccess -> stringResource(R.string.onboarding_grant_first)
                    !status.isAccessibilityEnabled -> stringResource(R.string.onboarding_grant_accessibility_first)
                    else -> stringResource(R.string.common_continue)
                }
                PrimaryPillButton(
                    label = label,
                    enabled = status.allRequiredPermissionsGranted,
                    isLoading = false,
                    onClick = onAdvanceStep,
                )
            }

            OnboardingStep.LOCATION_AND_CLONE -> {
                OutlinedButton(
                    onClick = {
                        feedback?.play(FeedbackCue.ROCKER)
                        if (status.hasAllFilesAccess) onLaunchFolderPicker() else onRequestStorageAccess()
                    },
                    enabled = !draft.isCloning && !draft.cloneSucceeded,
                    shape = CircleShape,
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = OnboardingButtonHeight)
                        .testTag("onboarding_pick_folder_button"),
                ) {
                    Icon(
                        imageVector = Icons.Rounded.FolderOpen,
                        contentDescription = null,
                        modifier = Modifier.size(18.dp),
                    )
                    Spacer(modifier = Modifier.width(8.dp))
                    Text(
                        text = when {
                            !status.hasAllFilesAccess -> stringResource(R.string.onboarding_grant_storage)
                            draft.selectedFolderPath.isNotBlank() -> stringResource(R.string.onboarding_change_folder)
                            else -> stringResource(R.string.onboarding_select_folder)
                        },
                        style = MaterialTheme.typography.titleMedium,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }

                val gitReady = !status.hasCheckedSystem || status.gitDiagnostic.isAvailable
                val canInstall = draft.selectedFolderPath.isNotBlank() &&
                    status.hasAllFilesAccess &&
                    gitReady &&
                    !draft.isCloning &&
                    !draft.cloneSucceeded
                SlideCommitButton(
                    label = stringResource(R.string.onboarding_slide_to_clone),
                    doneLabel = stringResource(R.string.onboarding_cloned),
                    errorLabel = stringResource(R.string.onboarding_clone_failed),
                    isPending = draft.isCloning,
                    isDone = draft.cloneSucceeded,
                    outcomeEvents = cloneOutcomeEvents,
                    enabled = canInstall,
                    progress = draft.cloneProgressFraction,
                    pendingLabelText = draft.cloneProgressText.takeIf { it.isNotBlank() },
                    onConfirm = {
                        if (!draft.isCloning && !draft.cloneSucceeded) {
                            onConfirmAndClone()
                        }
                    },
                )
            }
        }
    }
}

private val OnboardingButtonHeight = 60.dp

@Composable
private fun PrimaryPillButton(
    label: String,
    enabled: Boolean,
    isLoading: Boolean,
    onClick: () -> Unit,
) {
    val feedback = LocalTapticSoundEngine.current
    Button(
        onClick = {
            if (!isLoading) {
                feedback?.play(FeedbackCue.ROCKER)
                onClick()
            }
        },
        enabled = enabled,
        shape = CircleShape,
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = OnboardingButtonHeight)
            .testTag("onboarding_primary_cta_button"),
    ) {
        if (isLoading) {
            CircularProgressIndicator(
                modifier = Modifier.size(20.dp),
                strokeWidth = 2.2.dp,
                color = MaterialTheme.colorScheme.onPrimary,
            )
            Spacer(modifier = Modifier.width(10.dp))
        }
        Text(
            text = label,
            style = MaterialTheme.typography.titleMedium,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

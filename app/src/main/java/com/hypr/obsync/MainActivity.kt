package com.hypr.obsync

import android.content.Intent
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.foundation.background
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import androidx.navigation.toRoute
import com.hypr.obsync.auth.findActivity
import com.hypr.obsync.data.feedback.FeedbackType
import com.hypr.obsync.data.github.GitHubRepoDto
import com.hypr.obsync.data.prefs.ThemeMode
import com.hypr.obsync.feedback.FeedbackCue
import com.hypr.obsync.feedback.LocalTapticSoundEngine
import com.hypr.obsync.sync.NetworkMonitor
import com.hypr.obsync.sync.PillToastBus
import com.hypr.obsync.ui.ObsyncEngineViewModel
import com.hypr.obsync.ui.ObsyncViewModel
import com.hypr.obsync.ui.components.GitHubAuthRenewalPage
import com.hypr.obsync.ui.components.GitignorePage
import com.hypr.obsync.ui.components.SyncHistoryPage
import com.hypr.obsync.ui.navigation.ObsyncRoute
import com.hypr.obsync.ui.screens.AboutScreen
import com.hypr.obsync.ui.screens.EngineHubScreen
import com.hypr.obsync.ui.screens.EngineHubTab
import com.hypr.obsync.ui.screens.FeedbackScreen
import com.hypr.obsync.ui.screens.ObsyncHeroScreen
import com.hypr.obsync.ui.screens.OnboardingScreen
import com.hypr.obsync.ui.theme.HeroCanvasBlack
import com.hypr.obsync.ui.theme.ObsyncTheme
import com.hypr.obsync.ui.theme.PureWhite
import com.hypr.obsync.util.ExternalIntentLauncher

class MainActivity : ComponentActivity() {

    private val viewModel: ObsyncViewModel by viewModels {
        ObsyncViewModel.factory(application)
    }

    private val engineViewModel: ObsyncEngineViewModel by viewModels {
        ObsyncEngineViewModel.factory(application)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.dark(HeroCanvasBlack.toArgb()),
            navigationBarStyle = SystemBarStyle.dark(HeroCanvasBlack.toArgb()),
        )

        viewModel.handleOAuthRedirect(intent?.data)
        viewModel.handleGitHubSetupRedirect(intent?.data)

        setContent {
            val engineState by engineViewModel.uiState.collectAsStateWithLifecycle()
            val systemDark = isSystemInDarkTheme()
            val useDarkTheme = true

            LaunchedEffect(useDarkTheme) {
                val barStyle = if (useDarkTheme) {
                    SystemBarStyle.dark(HeroCanvasBlack.toArgb())
                } else {
                    SystemBarStyle.light(PureWhite.toArgb(), PureWhite.toArgb())
                }
                enableEdgeToEdge(
                    statusBarStyle = barStyle,
                    navigationBarStyle = barStyle,
                )
            }

            ObsyncTheme(darkTheme = useDarkTheme) {
                CompositionLocalProvider(LocalTapticSoundEngine provides viewModel.tapticEngine) {
                    ObsyncRoot(
                        viewModel = viewModel,
                        engineViewModel = engineViewModel,
                        onRequestAllFilesAccess = {
                            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                                viewModel.markPermissionAttempt("storage")
                                ExternalIntentLauncher.openAllFilesAccess(this) { errMsg ->
                                    viewModel.reportSettingsLaunchError("storage", errMsg)
                                }
                            }
                        },
                        onOpenAccessibilitySettings = {
                            viewModel.markPermissionAttempt("accessibility")
                            ExternalIntentLauncher.openAccessibilitySettings(this) { errMsg ->
                                viewModel.reportSettingsLaunchError("accessibility", errMsg)
                            }
                        },
                        onRequestBatteryOptimization = {
                            viewModel.markPermissionAttempt("battery")
                            ExternalIntentLauncher.openBatteryOptimizationRequest(this) { errMsg ->
                                viewModel.reportSettingsLaunchError("battery", errMsg)
                            }
                        },
                        onOpenBatteryOptimizationList = {
                            ExternalIntentLauncher.openBatteryOptimizationList(this) { errMsg ->
                                viewModel.reportSettingsLaunchError("battery", errMsg)
                            }
                        },
                    )
                }
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        viewModel.handleOAuthRedirect(intent.data)
        viewModel.handleGitHubSetupRedirect(intent.data)
    }
}

@Composable
private fun ObsyncRoot(
    viewModel: ObsyncViewModel,
    engineViewModel: ObsyncEngineViewModel,
    onRequestAllFilesAccess: () -> Unit,
    onOpenAccessibilitySettings: () -> Unit,
    onRequestBatteryOptimization: () -> Unit,
    onOpenBatteryOptimizationList: () -> Unit,
) {
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    val feedbackDrafts by viewModel.feedbackDrafts.collectAsStateWithLifecycle()
    val engineState by engineViewModel.uiState.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val feedback = LocalTapticSoundEngine.current

    val folderPickerLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocumentTree(),
    ) { uri ->
        viewModel.onFolderSelectedFromPicker(uri)
    }

    val engineScanPickerLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocumentTree(),
    ) { uri ->
        engineViewModel.scanLocalFolder(uri)
    }

    val lifecycleOwner = LocalLifecycleOwner.current
    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_RESUME -> {
                    PillToastBus.setAppInForeground(true)
                    viewModel.recordSessionHeartbeat()
                    viewModel.refreshSystemChecks()
                    val current = viewModel.uiState.value
                    if (NetworkMonitor.isOnline(context)) {
                        if (current.settings.isSignedIn &&
                            current.isGitHubAuthValid &&
                            (current.cloneDraft.isSheetVisible || (current.isCloneMissing && (current.installationState.needsGitHubInstallation || current.repositories.isEmpty())))
                        ) {
                            viewModel.loadRepositories()
                        }
                        if (current.settings.masterEnabled && !current.isCloneMissing) {
                            viewModel.checkRemoteUpdatesNow(
                                showToast = false,
                                pullIfWatcherEnabled = current.settings.watcherEnabled,
                            )
                        } else if (current.settings.isSignedIn && current.activeVault != null) {
                            viewModel.verifyVaultAuthorizationIfNeeded()
                        }
                    }
                }

                Lifecycle.Event.ON_PAUSE -> {
                    PillToastBus.setAppInForeground(false)
                }

                else -> Unit
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose {
            PillToastBus.setAppInForeground(false)
            lifecycleOwner.lifecycle.removeObserver(observer)
        }
    }

    LaunchedEffect(Unit) {
        viewModel.openRepoPickerEvents.collect { url ->
            ExternalIntentLauncher.openUrlInCustomTab(context, url) { errMsg ->
                viewModel.reportGitHubBrowserError(errMsg)
            }
        }
    }

    val onSignInWithGitHub = remember(viewModel, context) {
        { viewModel.signInWithGitHub(context.findActivity()) }
    }
    val onOpenGitHubRepoPicker = remember(viewModel, context) {
        { viewModel.openGitHubRepoPicker(context) }
    }
    val onLaunchFolderPicker: () -> Unit = remember(folderPickerLauncher, viewModel) {
        {
            runCatching { folderPickerLauncher.launch(null) }
                .onFailure { err -> viewModel.reportFolderPickerLaunchError(err) }
        }
    }
    val onRefreshRepos = remember(viewModel) { { viewModel.loadRepositories() } }
    val onManualPull = remember(viewModel) { { viewModel.triggerManualPull() } }
    val onManualPush = remember(viewModel) { { viewModel.triggerManualPush() } }
    val onManualSync = remember(viewModel) { { viewModel.triggerManualSync() } }
    val onRetryRepoValidation = remember(viewModel) {
        { repo: GitHubRepoDto -> viewModel.validateSelectedRepo(repo) }
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(HeroCanvasBlack),
    ) {
        if (!uiState.onboarding.isHydrated) return@Box

        val navController = rememberNavController()
        val startDestination: ObsyncRoute = remember {
            if (uiState.onboarding.isActive) ObsyncRoute.Onboarding else ObsyncRoute.Hero
        }

        // Sync onboarding completion / reset with the root NavHost cleanly without flashing.
        LaunchedEffect(uiState.onboarding.isActive) {
            if (!uiState.onboarding.isActive && navController.currentBackStackEntry?.destination?.route?.contains("Onboarding") == true) {
                navController.navigate(ObsyncRoute.Hero) {
                    popUpTo(ObsyncRoute.Onboarding) { inclusive = true }
                    launchSingleTop = true
                }
            } else if (uiState.onboarding.isActive && navController.currentBackStackEntry?.destination?.route?.contains("Onboarding") != true) {
                navController.navigate(ObsyncRoute.Onboarding) {
                    popUpTo(navController.graph.id) { inclusive = true }
                    launchSingleTop = true
                }
            }
        }

        val slideSpec = remember {
            spring<androidx.compose.ui.unit.IntOffset>(
                dampingRatio = Spring.DampingRatioNoBouncy,
                stiffness = Spring.StiffnessMediumLow,
            )
        }

        NavHost(
            navController = navController,
            startDestination = startDestination,
            enterTransition = {
                slideInHorizontally(animationSpec = slideSpec, initialOffsetX = { it }) +
                    fadeIn(animationSpec = tween(durationMillis = 160))
            },
            exitTransition = {
                fadeOut(animationSpec = tween(durationMillis = 160))
            },
            popEnterTransition = {
                fadeIn(animationSpec = tween(durationMillis = 160))
            },
            popExitTransition = {
                slideOutHorizontally(animationSpec = slideSpec, targetOffsetX = { it }) +
                    fadeOut(animationSpec = tween(durationMillis = 160))
            },
        ) {
            composable<ObsyncRoute.Onboarding>(
                enterTransition = { fadeIn(animationSpec = tween(durationMillis = 260)) },
                exitTransition = { fadeOut(animationSpec = tween(durationMillis = 260)) },
            ) {
                OnboardingScreen(
                    uiState = uiState,
                    cloneOutcomeEvents = viewModel.cloneOutcomeEvents,
                    onSetStep = viewModel::setOnboardingStep,
                    onAdvanceStep = viewModel::advanceOnboardingStep,
                    onBackStep = viewModel::goBackOnboardingStep,
                    onRetryGitCheck = { viewModel.refreshSystemChecks(forceGitProbe = true) },
                    onSignInWithGitHub = onSignInWithGitHub,
                    onSignInWithPat = viewModel::signInWithPat,
                    onSignOut = viewModel::signOutGitHub,
                    onOpenGitHubRepoPicker = onOpenGitHubRepoPicker,
                    onRefreshRepos = onRefreshRepos,
                    onSearchQueryChange = viewModel::updateRepoSearchQuery,
                    onSelectRepo = viewModel::selectRepoForClone,
                    onRetryRepoValidation = onRetryRepoValidation,
                    onRequestStorageAccess = onRequestAllFilesAccess,
                    onRequestAccessibility = onOpenAccessibilitySettings,
                    onRequestBatteryOptimization = onRequestBatteryOptimization,
                    onDismissPermissionFeedback = viewModel::dismissPermissionFeedback,
                    onLaunchFolderPicker = onLaunchFolderPicker,
                    onConfirmAndClone = viewModel::executeClone,
                )
            }

            composable<ObsyncRoute.Hero>(
                enterTransition = { fadeIn(animationSpec = tween(durationMillis = 260)) },
                exitTransition = { fadeOut(animationSpec = tween(durationMillis = 180)) },
                popEnterTransition = { fadeIn(animationSpec = tween(durationMillis = 180)) },
            ) {
                ObsyncHeroScreen(
                    uiState = uiState,
                    onToggleMaster = viewModel::setMasterEnabled,
                    onOpenGitHubSheet = viewModel::openGitHubSetupSheet,
                    onDismissGitHubSheet = viewModel::dismissGitHubSetupSheet,
                    onOpenGitHubRenewalPage = viewModel::recordGitHubRenewalOpened,
                    onCompleteGitHubRenewalPage = viewModel::recordGitHubRenewalCompleted,
                    onLaunchFolderPicker = onLaunchFolderPicker,
                    onCloneNowClick = viewModel::executeClone,
                    onRequestStorageAccess = onRequestAllFilesAccess,
                    onRequestBatteryOptimization = onRequestBatteryOptimization,
                    onRequestAccessibility = onOpenAccessibilitySettings,
                    onDismissPermissionFeedback = viewModel::dismissPermissionFeedback,
                    onRetryGitCheck = { viewModel.refreshSystemChecks(forceGitProbe = true) },
                    onManualPull = onManualPull,
                    onManualPush = onManualPush,
                    onManualSync = onManualSync,
                    onOpenConflictResolver = viewModel::openConflictResolver,
                    onDismissConflictResolver = viewModel::dismissConflictResolver,
                    onResolveConflict = viewModel::resolveConflict,
                    onToggleGitignorePattern = viewModel::toggleGitignorePattern,
                    onToggleBatteryOptimization = { enable ->
                        if (enable) {
                            onRequestBatteryOptimization()
                        } else {
                            onOpenBatteryOptimizationList()
                        }
                    },
                    onSoundEffectsChange = viewModel::setSoundEffectsEnabled,
                    onHapticsChange = viewModel::setHapticsEnabled,
                    onRemoveObsync = viewModel::removeObsync,
                    onSignOut = viewModel::signOutGitHub,
                    onClearSyncLogs = viewModel::clearSyncLogs,
                    onSignInWithGitHub = onSignInWithGitHub,
                    onOpenGitHubRepoPicker = onOpenGitHubRepoPicker,
                    onSignInWithPat = viewModel::signInWithPat,
                    onRefreshRepos = onRefreshRepos,
                    onSearchQueryChange = viewModel::updateRepoSearchQuery,
                    onSelectRepo = viewModel::selectRepoForClone,
                    onRetryRepoValidation = onRetryRepoValidation,
                    onConfirmValidatedRepo = viewModel::confirmValidatedRepo,
                    onToggleSubfolder = viewModel::setCloneIntoSubfolder,
                    engineAutoResolvedCount = engineState.autoResolvedCount,
                    enginePendingReviewCount = engineState.pendingReviewCount,
                    engineTotalSnapshotsCount = engineState.totalSnapshotsCount,
                    onOpenEngineHub = { tab ->
                        engineViewModel.refreshRepoGitConfig()
                        navController.navigate(ObsyncRoute.EngineHub(tab.name)) {
                            launchSingleTop = true
                        }
                    },
                    onOpenGitignore = {
                        navController.navigate(ObsyncRoute.Gitignore) { launchSingleTop = true }
                    },
                    onOpenSyncHistory = {
                        navController.navigate(ObsyncRoute.SyncHistory) { launchSingleTop = true }
                    },
                    onOpenGitHubRenewalRoute = {
                        navController.navigate(ObsyncRoute.GitHubRenewal) { launchSingleTop = true }
                    },
                    onOpenSuggestFeature = {
                        navController.navigate(ObsyncRoute.Feedback(FeedbackType.FEATURE.routeKey)) {
                            launchSingleTop = true
                        }
                    },
                    onOpenReportBug = {
                        navController.navigate(ObsyncRoute.Feedback(FeedbackType.BUG.routeKey)) {
                            launchSingleTop = true
                        }
                    },
                    onOpenAbout = {
                        navController.navigate(ObsyncRoute.About) { launchSingleTop = true }
                    },
                    onThemeModeChange = engineViewModel::setThemeMode,
                )
            }

            composable<ObsyncRoute.Gitignore> {
                GitignorePage(
                    activePatterns = uiState.maintenance.gitignorePatterns,
                    isUpdating = uiState.maintenance.isUpdatingGitignore,
                    onTogglePattern = viewModel::toggleGitignorePattern,
                    onBack = {
                        feedback?.play(FeedbackCue.UNDO)
                        navController.popBackStack()
                    },
                )
            }

            composable<ObsyncRoute.SyncHistory> {
                SyncHistoryPage(
                    logs = uiState.syncLogs,
                    onClearLogs = viewModel::clearSyncLogs,
                    onBack = {
                        feedback?.play(FeedbackCue.UNDO)
                        navController.popBackStack()
                    },
                )
            }

            composable<ObsyncRoute.GitHubRenewal> {
                GitHubAuthRenewalPage(
                    uiState = uiState,
                    onSignInWithGitHub = onSignInWithGitHub,
                    onSignInWithPat = viewModel::signInWithPat,
                    onSignOut = viewModel::signOutGitHub,
                    onOpenGitHubRepoPicker = onOpenGitHubRepoPicker,
                    onDone = {
                        viewModel.recordGitHubRenewalCompleted()
                        navController.popBackStack()
                    },
                    onBack = {
                        feedback?.play(FeedbackCue.UNDO)
                        if (uiState.settings.isSignedIn && uiState.isGitHubAuthValid) {
                            viewModel.recordGitHubRenewalCompleted()
                        }
                        navController.popBackStack()
                    },
                )
            }

            composable<ObsyncRoute.EngineHub> { backStackEntry ->
                val route = backStackEntry.toRoute<ObsyncRoute.EngineHub>()
                val initialTab = remember(route.initialTab) {
                    runCatching { EngineHubTab.valueOf(route.initialTab) }
                        .getOrDefault(EngineHubTab.REVIEW)
                }
                var activeTab by rememberSaveable(route.initialTab) { mutableStateOf(initialTab) }

                EngineHubScreen(
                    engineState = engineState,
                    activeTab = activeTab,
                    onSelectTab = { activeTab = it },
                    onBack = { navController.popBackStack() },
                    onLaunchFolderScan = {
                        runCatching { engineScanPickerLauncher.launch(null) }
                    },
                    onComputeHunks = engineViewModel::computeHunks,
                    onSelectHunkChoice = engineViewModel::selectHunkChoice,
                    onResolveSnapshot = engineViewModel::resolveSnapshot,
                    onUndoSnapshot = engineViewModel::undoSnapshot,
                    onClearSnapshots = engineViewModel::clearSnapshots,
                    onSelectFilter = engineViewModel::setSnapshotFilter,
                    onSetWindowsGuide = engineViewModel::setWindowsGuide,
                    onToggleAutoNormalize = engineViewModel::setAutoNormalizeLineEndings,
                    onRefreshGitConfig = engineViewModel::refreshRepoGitConfig,
                    onApplyGitConfig = engineViewModel::applyHardenedGitConfig,
                    onDismissStatus = engineViewModel::clearStatusMessage,
                )
            }

            composable<ObsyncRoute.Feedback> { backStackEntry ->
                val route = backStackEntry.toRoute<ObsyncRoute.Feedback>()
                val feedbackType = remember(route.kind) { FeedbackType.fromRouteKey(route.kind) }
                FeedbackScreen(
                    type = feedbackType,
                    draft = feedbackDrafts.forType(feedbackType),
                    onTitleChange = { viewModel.updateFeedbackTitle(feedbackType, it) },
                    onDescriptionChange = { viewModel.updateFeedbackDescription(feedbackType, it) },
                    onIncludeDiagnosticsChange = { viewModel.updateFeedbackIncludeDiagnostics(feedbackType, it) },
                    onSubmit = { viewModel.submitFeedback(feedbackType) },
                    onClearError = { viewModel.clearFeedbackError(feedbackType) },
                    onSuccessComplete = {
                        viewModel.resetFeedbackDraft(feedbackType)
                        navController.popBackStack()
                    },
                    onBack = { navController.popBackStack() },
                )
            }

            composable<ObsyncRoute.About> {
                AboutScreen(
                    onBack = { navController.popBackStack() },
                )
            }
        }
    }
}

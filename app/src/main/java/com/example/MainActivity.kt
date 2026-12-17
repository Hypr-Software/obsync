package com.example

import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.browser.customtabs.CustomTabsIntent
import androidx.compose.animation.Crossfade
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.auth.configureAppCheck
import com.example.auth.findActivity
import com.example.feedback.LocalTapticSoundEngine
import com.example.sync.NetworkMonitor
import com.example.sync.PillToastBus
import com.example.ui.ObsyncViewModel
import com.example.ui.screens.ObsyncHeroScreen
import com.example.ui.screens.OnboardingScreen
import com.example.ui.theme.HeroCanvasBlack
import com.example.ui.theme.ObsyncTheme

class MainActivity : ComponentActivity() {

    private val viewModel: ObsyncViewModel by viewModels {
        ObsyncViewModel.factory(application)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        // Configure Firebase App Check with launch intent before any UI, ViewModels, or Firebase calls.
        configureAppCheck(this, intent)

        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.dark(HeroCanvasBlack.toArgb()),
            navigationBarStyle = SystemBarStyle.dark(HeroCanvasBlack.toArgb()),
        )

        // Recover any pending Firebase OAuth Chrome Custom Tab result if the Activity was recreated.
        viewModel.checkPendingFirebaseAuthResult()
        viewModel.handleGitHubSetupRedirect(intent?.data)

        setContent {
            ObsyncTheme(darkTheme = true) {
                CompositionLocalProvider(LocalTapticSoundEngine provides viewModel.tapticEngine) {
                    ObsyncRoot(
                        viewModel = viewModel,
                        onRequestAllFilesAccess = { openAllFilesAccessSettings() },
                        onOpenAccessibilitySettings = { openAccessibilitySettings() },
                        onRequestBatteryOptimization = { openBatteryOptimizationSettings() },
                    )
                }
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        viewModel.handleGitHubSetupRedirect(intent.data)
    }

    override fun onStart() {
        super.onStart()
        viewModel.checkPendingFirebaseAuthResult()
    }

    private fun openAllFilesAccessSettings() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            viewModel.markPermissionAttempt("storage")
            val intent = Intent(
                Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION,
                Uri.parse("package:$packageName"),
            )
            runCatching { startActivity(intent) }.onFailure {
                runCatching {
                    startActivity(Intent(Settings.ACTION_MANAGE_ALL_FILES_ACCESS_PERMISSION))
                }.onFailure { fallbackErr ->
                    val errMsg = fallbackErr.localizedMessage ?: "Failed opening All Files Access settings"
                    (application as? ObsyncApplication)?.container?.telemetryClient?.recordError(
                        eventType = "settings_intent_error",
                        message = errMsg,
                        throwable = fallbackErr,
                        context = mapOf("permission" to "storage"),
                    )
                    viewModel.reportSettingsLaunchError("storage", errMsg)
                }
            }
        }
    }

    private fun openAccessibilitySettings() {
        viewModel.markPermissionAttempt("accessibility")
        runCatching {
            startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
        }.onFailure { err ->
            val errMsg = err.localizedMessage ?: "Failed opening Accessibility settings"
            (application as? ObsyncApplication)?.container?.telemetryClient?.recordError(
                eventType = "settings_intent_error",
                message = errMsg,
                throwable = err,
                context = mapOf("permission" to "accessibility"),
            )
            viewModel.reportSettingsLaunchError("accessibility", errMsg)
        }
    }

    private fun openBatteryOptimizationSettings() {
        viewModel.markPermissionAttempt("battery")
        val directIntent = Intent(
            Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS,
            Uri.parse("package:$packageName"),
        )
        runCatching { startActivity(directIntent) }.onFailure {
            runCatching {
                startActivity(Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS))
            }.onFailure { fallbackErr ->
                val errMsg = fallbackErr.localizedMessage ?: "Failed opening Battery Optimization settings"
                (application as? ObsyncApplication)?.container?.telemetryClient?.recordError(
                    eventType = "settings_intent_error",
                    message = errMsg,
                    throwable = fallbackErr,
                    context = mapOf("permission" to "battery"),
                )
                viewModel.reportSettingsLaunchError("battery", errMsg)
            }
        }
    }
}

@Composable
private fun ObsyncRoot(
    viewModel: ObsyncViewModel,
    onRequestAllFilesAccess: () -> Unit,
    onOpenAccessibilitySettings: () -> Unit,
    onRequestBatteryOptimization: () -> Unit,
) {
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    val context = LocalContext.current

    val folderPickerLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocumentTree(),
    ) { uri ->
        viewModel.onFolderSelectedFromPicker(uri)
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
            val targetUri = Uri.parse(url)
            runCatching {
                CustomTabsIntent.Builder().build().launchUrl(context, targetUri)
            }.onFailure {
                runCatching {
                    context.startActivity(Intent(Intent.ACTION_VIEW, targetUri))
                }.onFailure { fallbackErr ->
                    val errMsg = fallbackErr.localizedMessage ?: "Failed opening GitHub repo picker"
                    (context.applicationContext as? ObsyncApplication)?.container?.telemetryClient?.recordError(
                        eventType = "browser_intent_error",
                        message = errMsg,
                        throwable = fallbackErr,
                    )
                    viewModel.reportGitHubBrowserError(errMsg)
                }
            }
        }
    }

    val onSignInWithFirebaseGitHub = remember(viewModel, context) {
        { viewModel.signInWithFirebaseGitHub(context.findActivity()) }
    }
    val onReauthenticateGitHub = remember(viewModel, context) {
        { viewModel.reauthenticateFirebaseGitHub(context.findActivity()) }
    }
    val onLinkGitHubAfterCollision = remember(viewModel, context) {
        { viewModel.linkGitHubAfterCollision(context.findActivity()) }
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
        { repo: com.example.data.github.GitHubRepoDto -> viewModel.validateSelectedRepo(repo) }
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(HeroCanvasBlack),
    ) {
        if (uiState.onboarding.isHydrated) {
            Crossfade(
                targetState = uiState.onboarding.isActive,
                animationSpec = tween(durationMillis = 260),
                label = "root_screen_crossfade",
            ) { showOnboarding ->
                if (showOnboarding) {
                    OnboardingScreen(
                        uiState = uiState,
                        cloneOutcomeEvents = viewModel.cloneOutcomeEvents,
                        onSetStep = viewModel::setOnboardingStep,
                        onAdvanceStep = viewModel::advanceOnboardingStep,
                        onBackStep = viewModel::goBackOnboardingStep,
                        onRetryGitCheck = { viewModel.refreshSystemChecks(forceGitProbe = true) },
                        onSignInWithFirebaseGitHub = onSignInWithFirebaseGitHub,
                        onReauthenticateGitHub = onReauthenticateGitHub,
                        onLinkGitHubAfterCollision = onLinkGitHubAfterCollision,
                        onDismissAuthCollision = viewModel::dismissCollisionPrompt,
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
                } else {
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
                        onAutoSyncChange = viewModel::setWatcherEnabled,
                        onSoundEffectsChange = viewModel::setSoundEffectsEnabled,
                        onHapticsChange = viewModel::setHapticsEnabled,
                        onRemoveObsync = viewModel::removeObsync,
                        onSignOut = viewModel::signOutGitHub,
                        onClearSyncLogs = viewModel::clearSyncLogs,
                        onSignInWithFirebaseGitHub = onSignInWithFirebaseGitHub,
                        onOpenGitHubRepoPicker = onOpenGitHubRepoPicker,
                        onLinkGitHubAfterCollision = onLinkGitHubAfterCollision,
                        onReauthenticateGitHub = onReauthenticateGitHub,
                        onDismissAuthCollision = viewModel::dismissCollisionPrompt,
                        onSignInWithPat = viewModel::signInWithPat,
                        onRefreshRepos = onRefreshRepos,
                        onSearchQueryChange = viewModel::updateRepoSearchQuery,
                        onSelectRepo = viewModel::selectRepoForClone,
                        onRetryRepoValidation = onRetryRepoValidation,
                        onConfirmValidatedRepo = viewModel::confirmValidatedRepo,
                        onToggleSubfolder = viewModel::setCloneIntoSubfolder,
                    )
                }
            }
        }
    }
}

package com.example.ui

import android.app.Activity
import android.app.Application
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.PowerManager
import androidx.browser.customtabs.CustomTabsIntent
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.example.ObsyncApplication
import com.example.R
import com.example.auth.GitHubAuthOutcome
import com.example.auth.classifyFirebaseAuthUnavailableReason
import com.example.data.github.AuthorizedReposResult
import com.example.data.github.GitHubRepoDto
import com.example.data.github.RemoteCommitCheckResult
import com.example.data.github.RepoValidationResult
import com.example.data.local.SyncLogEntity
import com.example.data.local.SyncOutcome
import com.example.data.local.SyncTrigger
import com.example.data.local.VaultEntity
import com.example.data.local.VaultSyncStatus
import com.example.data.prefs.ObsyncPreferences
import com.example.data.prefs.ObsyncSettings
import com.example.feedback.FeedbackCue
import com.example.feedback.TapticSoundEngine
import com.example.git.ConflictEntry
import com.example.git.ConflictResolutionChoice
import com.example.git.StoragePathResolver
import com.example.git.SyncPhase
import com.example.service.ObsyncAccessibilityService
import com.example.sync.NetworkMonitor
import com.example.sync.SyncOrchestrator
import com.example.sync.SyncScheduler
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

class ObsyncViewModel(application: Application) : AndroidViewModel(application) {

    private val app = application as ObsyncApplication
    private val container = app.container
    val tapticEngine: TapticSoundEngine = container.tapticSoundEngine

    private val systemStatusFlow = MutableStateFlow(SystemStatusState())
    private val reposFlow = MutableStateFlow<List<GitHubRepoDto>>(emptyList())
    private val isLoadingReposFlow = MutableStateFlow(false)
    private val repoErrorFlow = MutableStateFlow("")
    private val repoSearchFlow = MutableStateFlow("")
    private val githubAuthFlow = MutableStateFlow(FirebaseGitHubAuthUiState())
    private val installationStateFlow = MutableStateFlow(GitHubInstallationUiState())
    private val repoValidationFlow = MutableStateFlow<RepoValidationState>(RepoValidationState.Idle)
    private val isValidatingPatFlow = MutableStateFlow(false)
    private val patErrorFlow = MutableStateFlow("")
    private val cloneDraftFlow = MutableStateFlow(CloneDraftState())
    private val isSyncingNowFlow = MutableStateFlow(false)
    private val activeSyncTriggerFlow = MutableStateFlow<SyncTrigger?>(null)
    private val isCheckingRemoteFlow = MutableStateFlow(false)
    private val maintenanceFlow = MutableStateFlow(VaultMaintenanceUiState())
    private val permissionsFeedbackFlow = MutableStateFlow("" to "")
    private val isHydratedFlow = MutableStateFlow(false)
    private val isOnboardingActiveFlow = MutableStateFlow(false)
    private val onboardingStepFlow = MutableStateFlow(OnboardingStep.WELCOME)

    private var repoValidationJob: Job? = null
    private var cachedProbedCustomPath: String? = null
    private var lastReportedGitBinaryError: String? = null
    private var pendingPermissionAttempt: String? = null
    private var lastAuthProbeTimestampMs: Long = 0L
    private val _openRepoPickerEvents = MutableSharedFlow<String>(extraBufferCapacity = 1)
    val openRepoPickerEvents = _openRepoPickerEvents.asSharedFlow()
    private val _cloneOutcomeEvents = MutableSharedFlow<Boolean>(extraBufferCapacity = 4)
    val cloneOutcomeEvents = _cloneOutcomeEvents.asSharedFlow()

    private val baseDataFlow = combine(
        container.preferences.settingsFlow,
        container.dao.observeActiveVault(),
        container.dao.observeSyncLogs(),
        systemStatusFlow,
        permissionsFeedbackFlow,
    ) { settings, vault, logs, sys, permFeedback ->
        Penta(settings, vault, logs, sys, permFeedback)
    }

    private val repoUiFlow = combine(
        reposFlow,
        isLoadingReposFlow,
        repoErrorFlow,
        repoSearchFlow,
        isCheckingRemoteFlow,
    ) { repos, loading, err, query, checking ->
        Penta(repos, loading, err, query, checking)
    }

    private val authAndCloneFlow = combine(
        githubAuthFlow,
        installationStateFlow,
        repoValidationFlow,
        isValidatingPatFlow,
        patErrorFlow,
    ) { auth, inst, validation, patLoad, patErr ->
        Penta(auth, inst, validation, patLoad, patErr)
    }

    private val livePhaseFlow = combine(
        cloneDraftFlow,
        container.syncOrchestrator.activeSyncPhase,
        container.syncOrchestrator.isAuthExpired,
        isSyncingNowFlow,
        activeSyncTriggerFlow,
        maintenanceFlow,
    ) { arr ->
        @Suppress("UNCHECKED_CAST")
        Hexa(
            arr[0] as CloneDraftState,
            arr[1] as SyncPhase?,
            arr[2] as Boolean,
            arr[3] as Boolean,
            arr[4] as SyncTrigger?,
            arr[5] as VaultMaintenanceUiState,
        )
    }

    private val onboardingUiFlow = combine(
        isHydratedFlow,
        isOnboardingActiveFlow,
        onboardingStepFlow,
    ) { hydrated, active, step ->
        OnboardingUiState(
            isHydrated = hydrated,
            isActive = active,
            currentStep = step,
        )
    }

    val uiState: StateFlow<ObsyncUiState> = combine(
        baseDataFlow,
        repoUiFlow,
        authAndCloneFlow,
        livePhaseFlow,
        onboardingUiFlow,
    ) { base, repoUi, authClone, live, onboarding ->
        ObsyncUiState(
            settings = base.first,
            activeVault = base.second,
            syncLogs = base.third,
            systemStatus = base.fourth,
            repositories = repoUi.first,
            isLoadingRepos = repoUi.second,
            repoErrorMessage = repoUi.third,
            repoSearchQuery = repoUi.fourth,
            isCheckingRemote = repoUi.fifth,
            githubAuth = authClone.first,
            installationState = authClone.second,
            repoValidation = authClone.third,
            isValidatingPat = authClone.fourth,
            patErrorMessage = authClone.fifth,
            cloneDraft = live.first,
            activeSyncPhase = live.second,
            isGitHubAuthValid = !live.third,
            isSyncingNow = live.fourth,
            activeSyncTrigger = live.fifth,
            maintenance = live.sixth,
            onboarding = onboarding,
            permissionsErrorMessage = base.fifth.first,
            permissionWarningMessage = base.fifth.second,
        )
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5000L),
        initialValue = ObsyncUiState(),
    )

    init {
        refreshSystemChecks()
        viewModelScope.launch {
            val settings = container.preferences.settingsFlow.first()
            val vault = container.dao.getActiveVault()
            val shouldShowOnboarding = !settings.onboardingCompleted &&
                vault == null &&
                (!settings.isSignedIn || settings.onboardingInProgress)
            if (shouldShowOnboarding) {
                isOnboardingActiveFlow.value = true
                if (!settings.onboardingInProgress) {
                    container.preferences.setOnboardingInProgress(true)
                }
                val initialStep = if (settings.isSignedIn) {
                    OnboardingStep.SELECT_REPO
                } else {
                    OnboardingStep.WELCOME
                }
                onboardingStepFlow.value = initialStep
                container.telemetryClient.recordEvent(
                    eventType = "onboarding_step",
                    message = "Onboarding started at ${initialStep.name.lowercase()}",
                    context = mapOf(
                        "step" to initialStep.name.lowercase(),
                        "action" to "started",
                    ),
                )
            } else {
                isOnboardingActiveFlow.value = false
            }
            isHydratedFlow.value = true

            if (settings.isSignedIn && NetworkMonitor.isOnline(app)) {
                if (vault == null) {
                    loadRepositories()
                } else if (settings.masterEnabled) {
                    checkRemoteUpdatesNow(
                        showToast = false,
                        pullIfWatcherEnabled = settings.watcherEnabled,
                    )
                } else {
                    verifyVaultAuthorizationIfNeeded()
                }
            }
        }
    }

    fun recordSessionHeartbeat() {
        viewModelScope.launch {
            val settings = container.preferences.currentSettings()
            val vault = container.dao.getActiveVault()
            container.telemetryClient.recordSessionHeartbeat(
                isSignedIn = settings.isSignedIn,
                masterEnabled = settings.masterEnabled,
                watcherEnabled = settings.watcherEnabled,
                hasVault = vault != null,
            )
        }
    }

    fun setOnboardingStep(step: OnboardingStep) {
        if (cloneDraftFlow.value.isCloning) return
        if (onboardingStepFlow.value != step) {
            container.telemetryClient.recordEvent(
                eventType = "onboarding_step",
                message = "Onboarding moved to ${step.name.lowercase()}",
                context = mapOf(
                    "step" to step.name.lowercase(),
                    "action" to "set",
                ),
            )
        }
        onboardingStepFlow.value = step
    }

    fun advanceOnboardingStep() {
        val prev = onboardingStepFlow.value
        val next = when (prev) {
            OnboardingStep.WELCOME -> OnboardingStep.CONNECT_GITHUB
            OnboardingStep.CONNECT_GITHUB -> OnboardingStep.SELECT_REPO
            OnboardingStep.SELECT_REPO -> OnboardingStep.PERMISSIONS
            OnboardingStep.PERMISSIONS -> OnboardingStep.LOCATION_AND_CLONE
            OnboardingStep.LOCATION_AND_CLONE -> OnboardingStep.LOCATION_AND_CLONE
        }
        if (next != prev) {
            container.telemetryClient.recordEvent(
                eventType = "onboarding_step",
                message = "Onboarding advanced to ${next.name.lowercase()}",
                context = mapOf(
                    "step" to next.name.lowercase(),
                    "from_step" to prev.name.lowercase(),
                    "action" to "advance",
                ),
            )
        }
        onboardingStepFlow.value = next
    }

    fun goBackOnboardingStep() {
        if (cloneDraftFlow.value.isCloning) return
        tapticEngine.play(FeedbackCue.UNDO)
        val curr = onboardingStepFlow.value
        val prev = when (curr) {
            OnboardingStep.WELCOME -> OnboardingStep.WELCOME
            OnboardingStep.CONNECT_GITHUB -> OnboardingStep.WELCOME
            OnboardingStep.SELECT_REPO -> OnboardingStep.CONNECT_GITHUB
            OnboardingStep.PERMISSIONS -> OnboardingStep.SELECT_REPO
            OnboardingStep.LOCATION_AND_CLONE -> OnboardingStep.PERMISSIONS
        }
        if (prev != curr) {
            container.telemetryClient.recordEvent(
                eventType = "onboarding_step",
                message = "Onboarding went back to ${prev.name.lowercase()}",
                context = mapOf(
                    "step" to prev.name.lowercase(),
                    "from_step" to curr.name.lowercase(),
                    "action" to "back",
                ),
            )
        }
        onboardingStepFlow.value = prev
    }

    fun refreshSystemChecks(forceGitProbe: Boolean = false) {
        viewModelScope.launch {
            val settings = container.preferences.currentSettings()
            val vault = container.dao.getActiveVault()

            val currentStatus = systemStatusFlow.value
            val shouldProbeGit = forceGitProbe ||
                !currentStatus.hasCheckedSystem ||
                !currentStatus.gitDiagnostic.isAvailable ||
                cachedProbedCustomPath != settings.customGitBinaryPath

            val diagnostic = if (shouldProbeGit) {
                cachedProbedCustomPath = settings.customGitBinaryPath
                withContext(Dispatchers.IO) {
                    container.binaryManager.probeVersion(settings.customGitBinaryPath)
                }.also { probed ->
                    if (!probed.isAvailable) {
                        val errMsg = probed.errorMessage.ifBlank { "Git binary unavailable" }
                        if (errMsg != lastReportedGitBinaryError) {
                            lastReportedGitBinaryError = errMsg
                            container.telemetryClient.recordError(
                                eventType = "git_binary_error",
                                message = errMsg,
                                context = mapOf("is_custom_binary" to probed.isCustomBinary),
                            )
                        }
                    } else {
                        if (lastReportedGitBinaryError != null) {
                            container.telemetryClient.recordEvent(
                                eventType = "git_binary_recovered",
                                message = "Git binary check succeeded after previous error",
                                context = mapOf("is_custom_binary" to probed.isCustomBinary),
                            )
                        }
                        lastReportedGitBinaryError = null
                    }
                }
            } else {
                currentStatus.gitDiagnostic
            }
            val storageOk = StoragePathResolver.hasAllFilesAccess(app)
            val a11yOk = ObsyncAccessibilityService.isEnabled(app)
            val powerManager = app.getSystemService(Context.POWER_SERVICE) as? PowerManager
            val batteryOk = powerManager?.isIgnoringBatteryOptimizations(app.packageName) == true
            val cloneExists = vault != null && withContext(Dispatchers.IO) {
                File(vault.localPath, ".git").exists()
            }

            systemStatusFlow.value = SystemStatusState(
                hasCheckedSystem = true,
                hasAllFilesAccess = storageOk,
                isAccessibilityEnabled = a11yOk,
                isBatteryOptimizationIgnored = batteryOk,
                gitDiagnostic = diagnostic,
                cloneExistsOnDisk = cloneExists,
            )

            evaluatePendingPermissionAttempt(
                storageOk = storageOk,
                a11yOk = a11yOk,
                batteryOk = batteryOk,
            )

            val setupComplete = settings.isSignedIn &&
                !container.syncOrchestrator.isAuthExpired.value &&
                vault != null &&
                cloneExists &&
                storageOk &&
                a11yOk &&
                batteryOk
            if (!setupComplete && settings.masterEnabled) {
                container.preferences.setMasterEnabled(false)
                SyncScheduler.cancelAllSyncWork(app)
            }

            if (cloneExists && vault != null) {
                container.syncOrchestrator.refreshPendingCount()
                refreshVaultMaintenanceInternal(
                    repoDir = File(vault.localPath),
                    defaultBranch = vault.defaultBranch,
                    customBinaryPath = settings.customGitBinaryPath,
                )
            } else {
                maintenanceFlow.value = VaultMaintenanceUiState()
            }
        }
    }

    private fun evaluatePendingPermissionAttempt(
        storageOk: Boolean,
        a11yOk: Boolean,
        batteryOk: Boolean,
    ) {
        val attempt = pendingPermissionAttempt ?: run {
            if (storageOk && a11yOk && batteryOk && permissionsFeedbackFlow.value.second.isNotBlank()) {
                permissionsFeedbackFlow.value = permissionsFeedbackFlow.value.first to ""
            }
            return
        }
        pendingPermissionAttempt = null
        val (stillDenied, label, warningMsg) = when (attempt) {
            "storage" -> Triple(
                !storageOk,
                "all_files_access",
                "All Files Access was not enabled. Find Obsync in system settings and allow access to manage files.",
            )

            "accessibility" -> Triple(
                !a11yOk,
                "accessibility_service",
                "Obsidian Focus Detection is still turned off. Enable Obsync under Accessibility Services to use Auto-Sync.",
            )

            "battery" -> Triple(
                !batteryOk,
                "battery_optimization",
                "Battery optimization is still restricting Obsync. Set Obsync to Unrestricted so syncs complete cleanly.",
            )

            else -> Triple(false, "", "")
        }
        if (stillDenied) {
            tapticEngine.play(FeedbackCue.NUDGE)
            permissionsFeedbackFlow.value = "" to warningMsg
            container.telemetryClient.recordEvent(
                eventType = "permission_not_granted",
                level = "warn",
                message = "User returned from settings without enabling $label",
                context = mapOf(
                    "permission" to label,
                    "is_onboarding" to isOnboardingActiveFlow.value,
                ),
            )
        } else {
            permissionsFeedbackFlow.value = "" to ""
            container.telemetryClient.recordEvent(
                eventType = "permission_granted",
                message = "Permission granted after returning from settings: $label",
                context = mapOf(
                    "permission" to label,
                    "is_onboarding" to isOnboardingActiveFlow.value,
                ),
            )
        }
    }

    fun markPermissionAttempt(permissionKey: String) {
        pendingPermissionAttempt = permissionKey
        permissionsFeedbackFlow.value = "" to ""
        container.telemetryClient.recordEvent(
            eventType = "permission_settings_opened",
            message = "Opened Android settings for $permissionKey",
            context = mapOf(
                "permission" to permissionKey,
                "is_onboarding" to isOnboardingActiveFlow.value,
            ),
        )
    }

    fun reportSettingsLaunchError(permissionKey: String, rawMessage: String) {
        pendingPermissionAttempt = null
        tapticEngine.play(FeedbackCue.NUDGE)
        val friendlyLabel = when (permissionKey) {
            "storage" -> "All Files Access"
            "accessibility" -> "Accessibility"
            "battery" -> "Battery Optimization"
            else -> "System"
        }
        val msg = "Unable to open $friendlyLabel settings on this device ($rawMessage). Open Android Settings manually to enable Obsync."
        permissionsFeedbackFlow.value = msg to ""
    }

    fun dismissPermissionFeedback() {
        permissionsFeedbackFlow.value = "" to ""
    }

    private suspend fun refreshVaultMaintenanceInternal(
        repoDir: File,
        defaultBranch: String,
        customBinaryPath: String,
    ) {
        val pending = container.maintenanceEngine.listPendingChanges(repoDir, customBinaryPath)
        val aheadBehind = container.maintenanceEngine.readAheadBehindCounts(
            repoDir = repoDir,
            defaultBranch = defaultBranch,
            customBinaryPath = customBinaryPath,
        )
        val conflicts = container.maintenanceEngine.scanConflicts(repoDir)
        val gitignore = container.maintenanceEngine.readGitignorePatterns(repoDir)
        maintenanceFlow.value = maintenanceFlow.value.copy(
            conflicts = conflicts,
            pendingChanges = pending,
            localOutgoingCount = pending.size + aheadBehind.aheadCommits,
            remoteIncomingCount = aheadBehind.behindCommits,
            gitignorePatterns = gitignore,
            isConflictSheetVisible = maintenanceFlow.value.isConflictSheetVisible && conflicts.isNotEmpty(),
        )
    }

    fun setMasterEnabled(enabled: Boolean) {
        viewModelScope.launch {
            if (enabled && !uiState.value.isSetupComplete) {
                tapticEngine.play(FeedbackCue.NUDGE)
                return@launch
            }
            if (enabled) {
                tapticEngine.play(FeedbackCue.REVEAL)
            } else {
                tapticEngine.play(FeedbackCue.UNCLASP)
            }
            container.preferences.setMasterEnabled(enabled)
            val updated = container.preferences.currentSettings()
            if (!enabled) {
                SyncScheduler.cancelAllSyncWork(app)
            } else {
                SyncScheduler.updateAllSchedules(app, updated)
                if (!uiState.value.isCloneMissing) {
                    checkRemoteUpdatesNow(
                        showToast = false,
                        pullIfWatcherEnabled = updated.watcherEnabled,
                    )
                }
            }
        }
    }

    fun checkRemoteUpdatesNow(
        showToast: Boolean = false,
        pullIfWatcherEnabled: Boolean = true,
    ) {
        if (isCheckingRemoteFlow.value || isSyncingNowFlow.value) return
        if (!NetworkMonitor.isOnline(app)) return
        viewModelScope.launch {
            val settings = container.preferences.currentSettings()
            if (!settings.masterEnabled || !settings.isSignedIn) return@launch
            isCheckingRemoteFlow.value = true
            try {
                container.syncOrchestrator.checkRemoteUpdatesAndPullIfNeeded(
                    showPillToast = showToast,
                    pullIfChanged = pullIfWatcherEnabled && settings.watcherEnabled,
                )
            } finally {
                isCheckingRemoteFlow.value = false
                refreshSystemChecks()
            }
        }
    }

    fun openGitHubSetupSheet() {
        val current = cloneDraftFlow.value
        cloneDraftFlow.value = current.copy(
            isSheetVisible = true,
            errorMessage = "",
        )
        viewModelScope.launch {
            val settings = container.preferences.currentSettings()
            if (settings.isSignedIn && !container.syncOrchestrator.isAuthExpired.value) {
                loadRepositories()
            }
        }
    }

    fun dismissGitHubSetupSheet() {
        cloneDraftFlow.value = cloneDraftFlow.value.copy(
            isSheetVisible = false,
            errorMessage = "",
        )
    }

    fun openGitHubRepoPicker(context: Context) {
        val targetUri = Uri.parse(uiState.value.githubRepoSelectionUrl)
        runCatching {
            CustomTabsIntent.Builder().build().launchUrl(context, targetUri)
        }.onFailure {
            runCatching {
                context.startActivity(Intent(Intent.ACTION_VIEW, targetUri))
            }.onFailure { fallbackErr ->
                tapticEngine.play(FeedbackCue.NUDGE)
                container.telemetryClient.recordError(
                    eventType = "browser_intent_error",
                    message = fallbackErr.localizedMessage ?: "Failed opening GitHub repo picker",
                    throwable = fallbackErr,
                    context = mapOf("is_onboarding" to isOnboardingActiveFlow.value),
                )
                repoErrorFlow.value = "Unable to open a web browser on this device. Install or enable a browser, or switch to a Personal Access Token."
            }
        }
    }

    fun reportGitHubBrowserError(rawMessage: String) {
        tapticEngine.play(FeedbackCue.NUDGE)
        repoErrorFlow.value = "Unable to open GitHub in a browser ($rawMessage). Enable a browser app or switch to a Personal Access Token."
    }

    fun verifyVaultAuthorizationIfNeeded(force: Boolean = false) {
        val now = System.currentTimeMillis()
        if (!force && now - lastAuthProbeTimestampMs < 45_000L) return
        if (!NetworkMonitor.isOnline(app)) return
        viewModelScope.launch {
            val settings = container.preferences.currentSettings()
            val vault = container.dao.getActiveVault() ?: return@launch
            if (!settings.isSignedIn) return@launch
            lastAuthProbeTimestampMs = System.currentTimeMillis()
            when (
                val check = container.gitHubRepository.checkRemoteHeadCommit(
                    token = settings.accessToken,
                    owner = vault.repoOwner,
                    repo = vault.repoName,
                    branch = vault.defaultBranch,
                    cachedEtag = "",
                )
            ) {
                is RemoteCommitCheckResult.Unauthorized -> {
                    container.syncOrchestrator.markAuthExpired()
                    container.telemetryClient.recordError(
                        eventType = "auth_probe_unauthorized",
                        message = "Background authorization verification returned 401 Unauthorized",
                        level = "warn",
                    )
                }

                is RemoteCommitCheckResult.NotModified, is RemoteCommitCheckResult.NewCommit -> {
                    container.syncOrchestrator.clearAuthExpired()
                }

                is RemoteCommitCheckResult.Error -> Unit
            }
        }
    }

    fun recordGitHubRenewalOpened() {
        githubAuthFlow.value = githubAuthFlow.value.copy(
            errorMessage = "",
            isUnavailable = false,
            noticeMessage = "",
        )
        patErrorFlow.value = ""
        container.telemetryClient.recordEvent(
            eventType = "auth_renewal_opened",
            message = "User opened GitHub authorization renewal panel",
            context = mapOf(
                "auth_method" to uiState.value.settings.authMethod.name,
                "has_active_vault" to (uiState.value.activeVault != null),
            ),
        )
    }

    fun recordGitHubRenewalCompleted() {
        container.telemetryClient.recordEvent(
            eventType = "auth_renewal_completed",
            message = "User finished GitHub authorization renewal panel",
            context = mapOf(
                "is_auth_valid" to uiState.value.isGitHubAuthValid,
                "is_signed_in" to uiState.value.settings.isSignedIn,
            ),
        )
        refreshSystemChecks()
        if (uiState.value.isSetupComplete) {
            checkRemoteUpdatesNow(showToast = false, pullIfWatcherEnabled = uiState.value.settings.watcherEnabled)
        }
    }

    fun selectRepoForClone(repo: GitHubRepoDto) {
        cloneDraftFlow.value = cloneDraftFlow.value.copy(
            selectedRepo = repo,
            errorMessage = "",
        )
        validateSelectedRepo(repo)
    }

    fun validateSelectedRepo(
        repo: GitHubRepoDto,
        contentsPermOverride: String = installationStateFlow.value.contentsPermission,
    ) {
        repoValidationJob?.cancel()
        repoValidationJob = viewModelScope.launch {
            val settings = container.preferences.currentSettings()
            if (!settings.isSignedIn) {
                tapticEngine.play(FeedbackCue.NUDGE)
                container.telemetryClient.recordError(
                    eventType = "repo_validation_failed",
                    message = "Repository validation blocked: user not signed in",
                    level = "warn",
                    context = mapOf("reason" to "not_signed_in"),
                )
                repoValidationFlow.value = RepoValidationState.Invalid(
                    repo = repo,
                    message = "Sign in to GitHub before verifying repository access.",
                )
                return@launch
            }
            if (!NetworkMonitor.isOnline(app)) {
                tapticEngine.play(FeedbackCue.NUDGE)
                container.telemetryClient.recordError(
                    eventType = "repo_validation_failed",
                    message = "Repository validation failed because device is offline",
                    level = "warn",
                    context = mapOf("reason" to "offline"),
                )
                repoValidationFlow.value = RepoValidationState.Invalid(
                    repo = repo,
                    message = "Device is offline. Connect to the internet to verify access.",
                )
                return@launch
            }
            repoValidationFlow.value = RepoValidationState.Validating(repo.id)
            try {
                when (
                    val result = container.gitHubRepository.validateRepository(
                        token = settings.accessToken,
                        repo = repo,
                        installationContentsPerm = contentsPermOverride,
                    )
                ) {
                    is RepoValidationResult.Valid -> {
                        container.syncOrchestrator.clearAuthExpired()
                        cloneDraftFlow.value = cloneDraftFlow.value.copy(selectedRepo = result.repo)
                        repoValidationFlow.value = RepoValidationState.Valid(
                            repo = result.repo,
                            canPush = result.canPush,
                            isEmptyRepo = result.isEmptyRepo,
                        )
                        tapticEngine.play(FeedbackCue.SEAL)
                    }

                    is RepoValidationResult.Unauthorized -> {
                        container.syncOrchestrator.markAuthExpired()
                        container.telemetryClient.recordError(
                            eventType = "repo_validation_failed",
                            message = "Repository validation returned 401 Unauthorized",
                            level = "warn",
                            context = mapOf("reason" to "unauthorized"),
                        )
                        repoValidationFlow.value = RepoValidationState.Invalid(
                            repo = repo,
                            message = "GitHub token expired (401). Refresh your session to continue.",
                        )
                        tapticEngine.play(FeedbackCue.NUDGE)
                    }

                    is RepoValidationResult.Invalid -> {
                        container.telemetryClient.recordError(
                            eventType = "repo_validation_failed",
                            message = result.message,
                            level = "warn",
                            context = mapOf("reason" to "invalid"),
                        )
                        repoValidationFlow.value = RepoValidationState.Invalid(
                            repo = repo,
                            message = result.message,
                        )
                        tapticEngine.play(FeedbackCue.NUDGE)
                    }
                }
            } catch (ce: CancellationException) {
                throw ce
            } catch (err: Throwable) {
                tapticEngine.play(FeedbackCue.NUDGE)
                val msg = err.localizedMessage ?: "Unexpected error verifying repository."
                container.telemetryClient.recordError(
                    eventType = "repo_validation_failed",
                    message = msg,
                    throwable = err,
                    context = mapOf("reason" to "exception"),
                )
                repoValidationFlow.value = RepoValidationState.Invalid(repo = repo, message = msg)
            }
        }
    }

    fun confirmValidatedRepo() {
        val valid = repoValidationFlow.value as? RepoValidationState.Valid ?: return
        cloneDraftFlow.value = cloneDraftFlow.value.copy(
            selectedRepo = valid.repo,
            isSheetVisible = false,
            errorMessage = "",
        )
        val draft = cloneDraftFlow.value
        if (draft.selectedFolderPath.isNotBlank() && StoragePathResolver.hasAllFilesAccess(app)) {
            executeClone()
        }
    }

    fun setCloneIntoSubfolder(intoSubfolder: Boolean) {
        if (isOnboardingActiveFlow.value) return
        tapticEngine.playToggle(intoSubfolder)
        cloneDraftFlow.value = cloneDraftFlow.value.copy(
            cloneIntoSubfolder = intoSubfolder,
        )
    }

    fun onFolderSelectedFromPicker(treeUri: Uri?) {
        if (treeUri == null) return
        val resolvedPath = StoragePathResolver.resolveTreeUriToPosixPath(app, treeUri)
        if (resolvedPath.isNullOrBlank()) {
            tapticEngine.play(FeedbackCue.NUDGE)
            container.telemetryClient.recordError(
                eventType = "folder_picker_error",
                message = "Could not resolve POSIX path from selected folder URI",
                level = "warn",
                context = mapOf("uri_authority" to (treeUri.authority ?: "unknown")),
            )
            cloneDraftFlow.value = cloneDraftFlow.value.copy(
                errorMessage = "Could not resolve POSIX path from selected folder. Choose a folder on internal storage.",
            )
            return
        }
        val forceSubfolder = isOnboardingActiveFlow.value || cloneDraftFlow.value.cloneIntoSubfolder
        cloneDraftFlow.value = cloneDraftFlow.value.copy(
            selectedTreeUri = treeUri.toString(),
            selectedFolderPath = resolvedPath,
            cloneIntoSubfolder = forceSubfolder,
            errorMessage = "",
        )
        val draft = cloneDraftFlow.value
        val repoValidated = repoValidationFlow.value is RepoValidationState.Valid
        if (!isOnboardingActiveFlow.value &&
            draft.selectedRepo != null &&
            repoValidated &&
            StoragePathResolver.hasAllFilesAccess(app)
        ) {
            executeClone()
        }
    }

    fun reportFolderPickerLaunchError(throwable: Throwable) {
        tapticEngine.play(FeedbackCue.NUDGE)
        container.telemetryClient.recordError(
            eventType = "folder_picker_launch_error",
            message = throwable.localizedMessage ?: "Unable to open system folder picker",
            throwable = throwable,
            context = mapOf("is_onboarding" to isOnboardingActiveFlow.value),
        )
        cloneDraftFlow.value = cloneDraftFlow.value.copy(
            errorMessage = "Could not open the device folder picker (${throwable.localizedMessage ?: "unavailable"}). Ensure Files app is enabled and try again.",
        )
    }

    fun executeClone() {
        val rawDraft = cloneDraftFlow.value
        val draft = if (isOnboardingActiveFlow.value && !rawDraft.cloneIntoSubfolder) {
            rawDraft.copy(cloneIntoSubfolder = true).also { cloneDraftFlow.value = it }
        } else {
            rawDraft
        }
        if (systemStatusFlow.value.hasCheckedSystem && !systemStatusFlow.value.gitDiagnostic.isAvailable) {
            val gitErr = systemStatusFlow.value.gitDiagnostic.errorMessage.ifBlank {
                "Native Git engine is unavailable on this device."
            }
            tapticEngine.play(FeedbackCue.NUDGE)
            container.telemetryClient.recordError(
                eventType = "clone_validation_error",
                message = gitErr,
                context = mapOf("reason" to "git_unavailable", "is_onboarding" to isOnboardingActiveFlow.value),
            )
            cloneDraftFlow.value = draft.copy(
                cloneSucceeded = false,
                errorMessage = gitErr,
            )
            _cloneOutcomeEvents.tryEmit(false)
            return
        }
        val repo = draft.selectedRepo
        if (repo == null) {
            tapticEngine.play(FeedbackCue.NUDGE)
            container.telemetryClient.recordError(
                eventType = "clone_validation_error",
                message = "Clone blocked: no repository selected",
                level = "warn",
                context = mapOf("reason" to "repo_missing", "is_onboarding" to isOnboardingActiveFlow.value),
            )
            cloneDraftFlow.value = draft.copy(
                cloneSucceeded = false,
                errorMessage = "Select your single repository on GitHub first.",
            )
            _cloneOutcomeEvents.tryEmit(false)
            return
        }
        val targetPath = draft.effectiveTargetPath
        if (targetPath.isBlank()) {
            tapticEngine.play(FeedbackCue.NUDGE)
            container.telemetryClient.recordError(
                eventType = "clone_validation_error",
                message = "Clone blocked: no destination folder chosen",
                level = "warn",
                context = mapOf("reason" to "folder_missing", "is_onboarding" to isOnboardingActiveFlow.value),
            )
            cloneDraftFlow.value = draft.copy(
                cloneSucceeded = false,
                errorMessage = "Pick a destination folder on your device.",
            )
            _cloneOutcomeEvents.tryEmit(false)
            return
        }
        if (StoragePathResolver.isProtectedPlainFolder(targetPath)) {
            tapticEngine.play(FeedbackCue.NUDGE)
            container.telemetryClient.recordError(
                eventType = "clone_validation_error",
                message = "Clone blocked: protected system folder selected",
                level = "warn",
                context = mapOf("reason" to "protected_folder", "is_onboarding" to isOnboardingActiveFlow.value),
            )
            cloneDraftFlow.value = draft.copy(
                cloneSucceeded = false,
                errorMessage = "Obsync requires a dedicated vault subfolder and cannot clone directly into Download, Documents, or storage root.",
            )
            _cloneOutcomeEvents.tryEmit(false)
            return
        }
        if (!StoragePathResolver.hasAllFilesAccess(app)) {
            tapticEngine.play(FeedbackCue.NUDGE)
            container.telemetryClient.recordError(
                eventType = "clone_validation_error",
                message = "Clone blocked: All Files Access permission missing",
                level = "warn",
                context = mapOf("reason" to "storage_permission_missing", "is_onboarding" to isOnboardingActiveFlow.value),
            )
            cloneDraftFlow.value = draft.copy(
                cloneSucceeded = false,
                errorMessage = "Grant All Files Access so native Git can write to shared storage.",
            )
            _cloneOutcomeEvents.tryEmit(false)
            return
        }
        if (!NetworkMonitor.isOnline(app)) {
            tapticEngine.play(FeedbackCue.NUDGE)
            container.telemetryClient.recordError(
                eventType = "clone_validation_error",
                message = "Clone blocked: device is offline",
                level = "warn",
                context = mapOf("reason" to "offline", "is_onboarding" to isOnboardingActiveFlow.value),
            )
            cloneDraftFlow.value = draft.copy(
                cloneSucceeded = false,
                errorMessage = NetworkMonitor.OFFLINE_TOAST_MESSAGE,
            )
            _cloneOutcomeEvents.tryEmit(false)
            return
        }

        viewModelScope.launch {
            try {
                val settings = container.preferences.currentSettings()
                if (!settings.isSignedIn) {
                    tapticEngine.play(FeedbackCue.NUDGE)
                    container.telemetryClient.recordError(
                        eventType = "clone_validation_error",
                        message = "Clone blocked: user is not signed in",
                        level = "warn",
                        context = mapOf("reason" to "not_signed_in", "is_onboarding" to isOnboardingActiveFlow.value),
                    )
                    cloneDraftFlow.value = cloneDraftFlow.value.copy(
                        cloneSucceeded = false,
                        errorMessage = "Sign in to GitHub first.",
                    )
                    _cloneOutcomeEvents.tryEmit(false)
                    return@launch
                }

                tapticEngine.play(FeedbackCue.DOWNLINK)
                cloneDraftFlow.value = cloneDraftFlow.value.copy(
                    isCloning = true,
                    cloneSucceeded = false,
                    cloneProgressText = "Preparing installation...",
                    cloneProgressFraction = null,
                    errorMessage = "",
                )
                container.telemetryClient.recordEvent(
                    eventType = "clone_started",
                    message = "Vault repository clone started",
                    context = mapOf(
                        "is_onboarding" to isOnboardingActiveFlow.value,
                        "into_subfolder" to draft.cloneIntoSubfolder,
                    ),
                )
                container.syncOrchestrator.setExternalPhase(SyncPhase.PULL)
                val authorName = settings.githubDisplayName.ifBlank { settings.githubUsername }
                val authorEmail = settings.githubEmail.ifBlank { "${settings.githubUsername}@users.noreply.github.com" }

                val result = try {
                    container.gitEngine.cloneRepository(
                        cloneUrl = repo.cloneUrl,
                        defaultBranch = repo.defaultBranch.ifBlank { "main" },
                        targetDir = File(targetPath),
                        token = settings.accessToken,
                        authorName = authorName,
                        authorEmail = authorEmail,
                        customBinaryPath = settings.customGitBinaryPath,
                        onProgress = { progress ->
                            val current = cloneDraftFlow.value
                            if (current.isCloning) {
                                cloneDraftFlow.value = current.copy(
                                    cloneProgressText = progress.statusText,
                                    cloneProgressFraction = progress.fraction,
                                )
                            }
                        },
                    )
                } finally {
                    container.syncOrchestrator.setExternalPhase(null)
                }

                container.dao.insertSyncLog(
                    SyncLogEntity(
                        vaultName = repo.fullName,
                        trigger = SyncTrigger.CLONE.name,
                        outcome = result.outcome.name,
                        summary = result.summary,
                        rawOutput = result.rawOutput,
                        durationMs = result.durationMs,
                    ),
                )

                if (result.outcome == SyncOutcome.CLONED) {
                    val wasOnboarding = isOnboardingActiveFlow.value
                    container.dao.upsertVault(
                        VaultEntity(
                            id = 1,
                            repoFullName = repo.fullName,
                            repoOwner = repo.owner.login,
                            repoName = repo.name,
                            cloneUrl = repo.cloneUrl,
                            defaultBranch = repo.defaultBranch.ifBlank { "main" },
                            localPath = targetPath,
                            treeUri = draft.selectedTreeUri,
                            autoSyncEnabled = true,
                            lastSyncStatus = VaultSyncStatus.SYNCED.name,
                            lastSyncMessage = result.summary,
                            lastSyncTimestamp = System.currentTimeMillis(),
                            lastCommitSha = result.commitSha,
                            lastCommitTimestamp = result.commitTimestampMs,
                            pendingChangesCount = result.pendingChangesCount,
                        ),
                    )
                    container.preferences.updateRemoteCheck(etag = null, timestamp = System.currentTimeMillis())
                    container.syncOrchestrator.clearAuthExpired()
                    if (wasOnboarding) {
                        tapticEngine.play(FeedbackCue.SEAL)
                        cloneDraftFlow.value = cloneDraftFlow.value.copy(
                            isCloning = false,
                            cloneSucceeded = true,
                            cloneProgressText = "Cloned",
                            cloneProgressFraction = 1f,
                            errorMessage = "",
                        )
                        _cloneOutcomeEvents.tryEmit(true)
                        kotlinx.coroutines.delay(950L)

                        cloneDraftFlow.value = CloneDraftState(isSheetVisible = false)
                        repoValidationFlow.value = RepoValidationState.Idle
                        container.preferences.setOnboardingCompleted(true)
                        val storageOk = StoragePathResolver.hasAllFilesAccess(app)
                        val a11yOk = ObsyncAccessibilityService.isEnabled(app)
                        val powerManager = app.getSystemService(Context.POWER_SERVICE) as? PowerManager
                        val batteryOk = powerManager?.isIgnoringBatteryOptimizations(app.packageName) == true
                        if (storageOk && a11yOk && batteryOk) {
                            container.preferences.setMasterEnabled(true)
                            SyncScheduler.updateAllSchedules(app, container.preferences.currentSettings())
                        }
                        isOnboardingActiveFlow.value = false
                        container.telemetryClient.recordEvent(
                            eventType = "onboarding_step",
                            message = "Onboarding completed",
                            context = mapOf(
                                "step" to "completed",
                                "all_permissions_granted" to (storageOk && a11yOk && batteryOk),
                            ),
                        )
                    } else {
                        cloneDraftFlow.value = CloneDraftState(isSheetVisible = false)
                        repoValidationFlow.value = RepoValidationState.Idle
                        _cloneOutcomeEvents.tryEmit(true)
                        tapticEngine.play(FeedbackCue.SEAL)
                    }
                    container.telemetryClient.recordEvent(
                        eventType = "clone_completed",
                        message = result.summary,
                        context = mapOf(
                            "duration_ms" to result.durationMs,
                            "is_onboarding" to wasOnboarding,
                        ),
                    )
                    refreshSystemChecks()
                } else {
                    if (SyncOrchestrator.isGitAuthFailureOutput(result.rawOutput) ||
                        SyncOrchestrator.isGitAuthFailureOutput(result.summary)
                    ) {
                        container.syncOrchestrator.markAuthExpired()
                    }
                    container.telemetryClient.recordError(
                        eventType = "clone_failed",
                        message = result.summary,
                        context = mapOf(
                            "duration_ms" to result.durationMs,
                            "is_onboarding" to isOnboardingActiveFlow.value,
                            "raw_output_tail" to result.rawOutput.takeLast(600),
                        ),
                        explicitSecrets = listOfNotNull(settings.accessToken.takeIf { it.isNotBlank() }),
                    )
                    cloneDraftFlow.value = cloneDraftFlow.value.copy(
                        isCloning = false,
                        cloneSucceeded = false,
                        cloneProgressText = "",
                        cloneProgressFraction = null,
                        errorMessage = result.summary,
                    )
                    _cloneOutcomeEvents.tryEmit(false)
                    tapticEngine.play(FeedbackCue.NUDGE)
                }
            } catch (ce: CancellationException) {
                cloneDraftFlow.value = cloneDraftFlow.value.copy(
                    isCloning = false,
                    cloneSucceeded = false,
                    cloneProgressText = "",
                    cloneProgressFraction = null,
                )
                throw ce
            } catch (err: Throwable) {
                val msg = err.localizedMessage ?: "Unexpected error during repository clone."
                container.telemetryClient.recordError(
                    eventType = "clone_exception",
                    message = msg,
                    throwable = err,
                    context = mapOf("is_onboarding" to isOnboardingActiveFlow.value),
                )
                cloneDraftFlow.value = cloneDraftFlow.value.copy(
                    isCloning = false,
                    cloneSucceeded = false,
                    cloneProgressText = "",
                    cloneProgressFraction = null,
                    errorMessage = msg,
                )
                _cloneOutcomeEvents.tryEmit(false)
                tapticEngine.play(FeedbackCue.NUDGE)
            }
        }
    }

    fun removeObsync(deleteLocalFiles: Boolean) {
        tapticEngine.play(FeedbackCue.UNDO)
        repoValidationJob?.cancel()
        viewModelScope.launch {
            val vault = container.dao.getActiveVault()
            container.preferences.setMasterEnabled(false)
            SyncScheduler.cancelAllSyncWork(app)
            if (deleteLocalFiles && vault != null && vault.localPath.isNotBlank()) {
                withContext(Dispatchers.IO) {
                    runCatching {
                        val target = File(vault.localPath)
                        if (target.exists()) {
                            target.deleteRecursively()
                        }
                    }.onFailure { err ->
                        container.telemetryClient.recordError(
                            eventType = "remove_obsync_delete_error",
                            message = err.localizedMessage ?: "Failed deleting local vault folder",
                            throwable = err,
                        )
                    }
                }
            }
            container.dao.clearActiveVault()
            container.dao.clearSyncLogs()
            container.preferences.clearRemoteCheck()
            container.firebaseGitHubAuthManager.signOut()
            container.gitHubRepository.signOut()
            container.syncOrchestrator.clearAuthExpired()
            container.preferences.setOnboardingCompleted(false)
            container.preferences.setOnboardingInProgress(true)

            reposFlow.value = emptyList()
            githubAuthFlow.value = FirebaseGitHubAuthUiState()
            installationStateFlow.value = GitHubInstallationUiState()
            repoValidationFlow.value = RepoValidationState.Idle
            cloneDraftFlow.value = CloneDraftState()
            maintenanceFlow.value = VaultMaintenanceUiState()
            onboardingStepFlow.value = OnboardingStep.WELCOME
            isOnboardingActiveFlow.value = true

            container.telemetryClient.recordEvent(
                eventType = "obsync_removed",
                message = "Obsync removed and returned to onboarding",
                context = mapOf("deleted_local_files" to deleteLocalFiles),
            )
            refreshSystemChecks()
        }
    }

    fun triggerManualPull() = triggerManualSync(SyncTrigger.MANUAL_PULL)

    fun triggerManualPush() = triggerManualSync(SyncTrigger.MANUAL_PUSH)

    fun triggerManualSync(trigger: SyncTrigger = SyncTrigger.MANUAL_SYNC) {
        if (isSyncingNowFlow.value) return
        viewModelScope.launch {
            val settings = container.preferences.currentSettings()
            if (!settings.masterEnabled) {
                return@launch
            }
            isSyncingNowFlow.value = true
            activeSyncTriggerFlow.value = trigger
            try {
                container.syncOrchestrator.performSync(
                    trigger = trigger,
                    showPillToast = false,
                )
            } finally {
                isSyncingNowFlow.value = false
                activeSyncTriggerFlow.value = null
                refreshSystemChecks()
            }
        }
    }

    fun openConflictResolver() {
        viewModelScope.launch {
            val vault = container.dao.getActiveVault() ?: return@launch
            val settings = container.preferences.currentSettings()
            refreshVaultMaintenanceInternal(
                repoDir = File(vault.localPath),
                defaultBranch = vault.defaultBranch,
                customBinaryPath = settings.customGitBinaryPath,
            )
            if (maintenanceFlow.value.conflicts.isNotEmpty()) {
                maintenanceFlow.value = maintenanceFlow.value.copy(isConflictSheetVisible = true)
                tapticEngine.play(FeedbackCue.SHAKE)
            }
        }
    }

    fun dismissConflictResolver() {
        tapticEngine.play(FeedbackCue.UNDO)
        maintenanceFlow.value = maintenanceFlow.value.copy(isConflictSheetVisible = false)
    }

    fun resolveConflict(entry: ConflictEntry, choice: ConflictResolutionChoice) {
        if (maintenanceFlow.value.resolvingConflictPath != null) return
        viewModelScope.launch {
            val vault = container.dao.getActiveVault() ?: return@launch
            val settings = container.preferences.currentSettings()
            maintenanceFlow.value = maintenanceFlow.value.copy(resolvingConflictPath = entry.conflictRelPath)
            val result = container.maintenanceEngine.resolveConflict(
                repoDir = File(vault.localPath),
                entry = entry,
                choice = choice,
            )
            maintenanceFlow.value = maintenanceFlow.value.copy(resolvingConflictPath = null)
            result.fold(
                onSuccess = {
                    tapticEngine.play(FeedbackCue.SEAL)
                    container.syncOrchestrator.refreshPendingCount()
                    refreshVaultMaintenanceInternal(
                        repoDir = File(vault.localPath),
                        defaultBranch = vault.defaultBranch,
                        customBinaryPath = settings.customGitBinaryPath,
                    )
                },
                onFailure = { err ->
                    tapticEngine.play(FeedbackCue.NUDGE)
                    container.telemetryClient.recordError(
                        eventType = "maintenance_error",
                        message = err.localizedMessage ?: "Failed resolving sync conflict",
                        throwable = err,
                        context = mapOf("action" to "resolve_conflict", "choice" to choice.name),
                    )
                },
            )
        }
    }

    fun toggleGitignorePattern(pattern: String, enabled: Boolean) {
        if (maintenanceFlow.value.isUpdatingGitignore) return
        viewModelScope.launch {
            val vault = container.dao.getActiveVault() ?: return@launch
            val settings = container.preferences.currentSettings()
            maintenanceFlow.value = maintenanceFlow.value.copy(isUpdatingGitignore = true)
            val result = container.maintenanceEngine.setGitignorePatternEnabled(
                repoDir = File(vault.localPath),
                rawPattern = pattern,
                enabled = enabled,
                customBinaryPath = settings.customGitBinaryPath,
            )
            maintenanceFlow.value = maintenanceFlow.value.copy(isUpdatingGitignore = false)
            result.fold(
                onSuccess = {
                    container.syncOrchestrator.refreshPendingCount()
                    refreshVaultMaintenanceInternal(
                        repoDir = File(vault.localPath),
                        defaultBranch = vault.defaultBranch,
                        customBinaryPath = settings.customGitBinaryPath,
                    )
                },
                onFailure = { err ->
                    tapticEngine.play(FeedbackCue.NUDGE)
                    container.telemetryClient.recordError(
                        eventType = "maintenance_error",
                        message = err.localizedMessage ?: "Failed updating .gitignore pattern",
                        throwable = err,
                        context = mapOf("action" to "toggle_gitignore", "enabled" to enabled),
                    )
                },
            )
        }
    }

    fun checkPendingFirebaseAuthResult() {
        viewModelScope.launch {
            try {
                val outcome = container.firebaseGitHubAuthManager.consumePendingAuthResult() ?: return@launch
                handleGitHubAuthOutcome(outcome)
            } catch (ce: CancellationException) {
                throw ce
            } catch (err: Throwable) {
                classifyFirebaseAuthUnavailableReason(err)?.let { reason ->
                    reportGitHubAuthUnavailable(reasonCode = reason, isRefresh = false)
                    return@launch
                }
                val msg = err.localizedMessage ?: "Failed recovering pending GitHub authentication."
                container.telemetryClient.recordError(
                    eventType = "auth_error",
                    message = msg,
                    throwable = err,
                    context = mapOf("method" to "pending_result"),
                )
                githubAuthFlow.value = FirebaseGitHubAuthUiState(errorMessage = msg)
            }
        }
    }

    /**
     * Handles the GitHub App Setup URL redirect (/github-installed).
     * Never trusts installation_id from the redirect URL alone — always re-queries
     * GET /user/installations and GET /user/installations/{id}/repositories to verify access.
     */
    fun handleGitHubSetupRedirect(uri: Uri?) {
        if (uri == null) return
        val isSetupRedirect = (uri.scheme == "https" && uri.path?.startsWith("/github-installed") == true) ||
            (uri.scheme == "obsync" && uri.host == "github" && uri.path?.startsWith("/installed") == true)
        if (!isSetupRedirect) return

        if (isOnboardingActiveFlow.value) {
            cloneDraftFlow.value = cloneDraftFlow.value.copy(
                isSheetVisible = false,
                errorMessage = "",
            )
            if (onboardingStepFlow.value == OnboardingStep.CONNECT_GITHUB) {
                onboardingStepFlow.value = OnboardingStep.SELECT_REPO
                container.telemetryClient.recordEvent(
                    eventType = "onboarding_step",
                    message = "Onboarding redirected to select_repo",
                    context = mapOf("step" to "select_repo", "action" to "github_redirect"),
                )
            }
        } else {
            cloneDraftFlow.value = cloneDraftFlow.value.copy(
                isSheetVisible = true,
                errorMessage = "",
            )
        }
        loadRepositories()
    }

    fun signInWithFirebaseGitHub(activity: Activity?) {
        if (!NetworkMonitor.isOnline(app)) {
            tapticEngine.play(FeedbackCue.NUDGE)
            val msg = "No internet connection. Connect to Wi-Fi or mobile data and try again."
            container.telemetryClient.recordError(
                eventType = "auth_error",
                message = msg,
                level = "warn",
                context = mapOf("method" to "firebase_github", "reason" to "offline"),
            )
            githubAuthFlow.value = FirebaseGitHubAuthUiState(errorMessage = msg)
            return
        }
        if (activity == null) {
            tapticEngine.play(FeedbackCue.NUDGE)
            container.telemetryClient.recordError(
                eventType = "auth_error",
                message = "Unable to open GitHub authentication without an active window.",
                context = mapOf("method" to "firebase_github", "reason" to "activity_null"),
            )
            githubAuthFlow.value = githubAuthFlow.value.copy(
                errorMessage = "Unable to open GitHub authentication without an active window.",
                noticeMessage = "",
            )
            return
        }
        container.telemetryClient.recordEvent(
            eventType = "auth_started",
            message = "GitHub Firebase OAuth sign-in started",
            context = mapOf(
                "method" to "firebase_github",
                "is_onboarding" to isOnboardingActiveFlow.value,
            ),
        )
        viewModelScope.launch {
            githubAuthFlow.value = FirebaseGitHubAuthUiState(isAuthenticating = true)
            try {
                val outcome = container.firebaseGitHubAuthManager.signInWithGitHub(activity)
                handleGitHubAuthOutcome(outcome)
            } catch (ce: CancellationException) {
                githubAuthFlow.value = FirebaseGitHubAuthUiState()
                throw ce
            } catch (err: Throwable) {
                classifyFirebaseAuthUnavailableReason(err)?.let { reason ->
                    reportGitHubAuthUnavailable(reasonCode = reason, isRefresh = false)
                    return@launch
                }
                tapticEngine.play(FeedbackCue.NUDGE)
                val msg = err.localizedMessage ?: "GitHub sign-in failed unexpectedly."
                container.telemetryClient.recordError(
                    eventType = "auth_outcome",
                    message = msg,
                    throwable = err,
                    context = mapOf("method" to "firebase_github", "outcome" to "exception"),
                )
                githubAuthFlow.value = FirebaseGitHubAuthUiState(errorMessage = msg)
            }
        }
    }

    fun linkGitHubAfterCollision(activity: Activity?) {
        if (!NetworkMonitor.isOnline(app)) {
            tapticEngine.play(FeedbackCue.NUDGE)
            val msg = "No internet connection. Connect to the internet to link your GitHub account."
            container.telemetryClient.recordError(
                eventType = "auth_error",
                message = msg,
                level = "warn",
                context = mapOf("method" to "firebase_link", "reason" to "offline"),
            )
            githubAuthFlow.value = githubAuthFlow.value.copy(errorMessage = msg, noticeMessage = "")
            return
        }
        if (activity == null) {
            tapticEngine.play(FeedbackCue.NUDGE)
            container.telemetryClient.recordError(
                eventType = "auth_error",
                message = "Unable to link GitHub without an active window.",
                context = mapOf("method" to "firebase_link", "reason" to "activity_null"),
            )
            githubAuthFlow.value = githubAuthFlow.value.copy(
                errorMessage = "Unable to link GitHub without an active window.",
                noticeMessage = "",
            )
            return
        }
        container.telemetryClient.recordEvent(
            eventType = "auth_started",
            message = "GitHub account linking started after collision",
            context = mapOf("method" to "firebase_link"),
        )
        viewModelScope.launch {
            val current = githubAuthFlow.value
            githubAuthFlow.value = current.copy(
                isLinkingAccount = true,
                errorMessage = "",
                isUnavailable = false,
                noticeMessage = "",
            )
            try {
                val outcome = if (container.firebaseGitHubAuthManager.isFirebaseSignedIn()) {
                    container.firebaseGitHubAuthManager.linkGitHubToCurrentUser(activity)
                } else {
                    container.firebaseGitHubAuthManager.signInWithGoogleAndLinkGitHub(activity)
                }
                handleGitHubAuthOutcome(outcome)
            } catch (ce: CancellationException) {
                githubAuthFlow.value = current.copy(isLinkingAccount = false)
                throw ce
            } catch (err: Throwable) {
                classifyFirebaseAuthUnavailableReason(err)?.let { reason ->
                    reportGitHubAuthUnavailable(reasonCode = reason, isRefresh = false)
                    return@launch
                }
                tapticEngine.play(FeedbackCue.NUDGE)
                val msg = err.localizedMessage ?: "Failed linking GitHub account."
                container.telemetryClient.recordError(
                    eventType = "auth_outcome",
                    message = msg,
                    throwable = err,
                    context = mapOf("method" to "firebase_link", "outcome" to "exception"),
                )
                githubAuthFlow.value = current.copy(isLinkingAccount = false, errorMessage = msg)
            }
        }
    }

    fun reauthenticateFirebaseGitHub(activity: Activity?) {
        if (!NetworkMonitor.isOnline(app)) {
            tapticEngine.play(FeedbackCue.NUDGE)
            val msg = "No internet connection. Connect to Wi-Fi or mobile data and try again."
            container.telemetryClient.recordError(
                eventType = "auth_error",
                message = msg,
                level = "warn",
                context = mapOf("method" to "firebase_reauth", "reason" to "offline"),
            )
            githubAuthFlow.value = FirebaseGitHubAuthUiState(errorMessage = msg)
            return
        }
        if (activity == null) {
            tapticEngine.play(FeedbackCue.NUDGE)
            container.telemetryClient.recordError(
                eventType = "auth_error",
                message = "Unable to refresh GitHub session without an active window.",
                context = mapOf("method" to "firebase_reauth", "reason" to "activity_null"),
            )
            githubAuthFlow.value = githubAuthFlow.value.copy(
                errorMessage = "Unable to refresh GitHub session without an active window.",
                noticeMessage = "",
            )
            return
        }
        container.telemetryClient.recordEvent(
            eventType = "auth_started",
            message = "GitHub OAuth reauthentication started",
            context = mapOf("method" to "firebase_reauth"),
        )
        viewModelScope.launch {
            githubAuthFlow.value = FirebaseGitHubAuthUiState(isReauthenticating = true)
            try {
                val outcome = container.firebaseGitHubAuthManager.reauthenticateGitHub(activity)
                handleGitHubAuthOutcome(outcome, isRefresh = true)
            } catch (ce: CancellationException) {
                githubAuthFlow.value = FirebaseGitHubAuthUiState()
                throw ce
            } catch (err: Throwable) {
                classifyFirebaseAuthUnavailableReason(err)?.let { reason ->
                    reportGitHubAuthUnavailable(reasonCode = reason, isRefresh = true)
                    return@launch
                }
                tapticEngine.play(FeedbackCue.NUDGE)
                val msg = err.localizedMessage ?: "GitHub session refresh failed unexpectedly."
                container.telemetryClient.recordError(
                    eventType = "auth_outcome",
                    message = msg,
                    throwable = err,
                    context = mapOf("method" to "firebase_reauth", "outcome" to "exception"),
                )
                githubAuthFlow.value = FirebaseGitHubAuthUiState(errorMessage = msg)
            }
        }
    }

    private fun reportGitHubAuthUnavailable(
        reasonCode: String,
        isRefresh: Boolean,
        message: String = app.getString(R.string.error_github_auth_unavailable),
    ) {
        container.telemetryClient.recordEvent(
            eventType = "auth_outcome",
            level = "warn",
            message = "GitHub Firebase OAuth unavailable",
            context = mapOf(
                "method" to "firebase_github",
                "outcome" to "unavailable",
                "reason" to reasonCode,
                "is_refresh" to isRefresh,
                "is_onboarding" to isOnboardingActiveFlow.value,
            ),
        )
        githubAuthFlow.value = FirebaseGitHubAuthUiState(
            errorMessage = message,
            isUnavailable = true,
        )
    }

    fun dismissCollisionPrompt() {
        tapticEngine.play(FeedbackCue.UNDO)
        githubAuthFlow.value = githubAuthFlow.value.copy(
            collisionEmail = "",
            collisionMessage = "",
            hasSignedInFirebaseUser = false,
            errorMessage = "",
            isUnavailable = false,
            noticeMessage = "",
        )
    }

    private suspend fun handleGitHubAuthOutcome(
        outcome: GitHubAuthOutcome,
        isRefresh: Boolean = false,
    ) {
        when (outcome) {
            is GitHubAuthOutcome.Success -> {
                val completed = container.gitHubRepository.completeFirebaseOAuthSignIn(
                    token = outcome.accessToken,
                    firebaseUid = outcome.firebaseUid,
                    fallbackEmail = outcome.email,
                    fallbackName = outcome.displayName,
                    fallbackAvatar = outcome.avatarUrl,
                )
                completed.fold(
                    onSuccess = {
                        tapticEngine.play(FeedbackCue.SEAL)
                        container.syncOrchestrator.clearAuthExpired()
                        githubAuthFlow.value = FirebaseGitHubAuthUiState()
                        container.telemetryClient.recordEvent(
                            eventType = "auth_outcome",
                            message = "GitHub Firebase OAuth succeeded",
                            context = mapOf(
                                "method" to "firebase_github",
                                "outcome" to "success",
                                "is_refresh" to isRefresh,
                                "is_onboarding" to isOnboardingActiveFlow.value,
                            ),
                        )
                        if (isOnboardingActiveFlow.value &&
                            onboardingStepFlow.value == OnboardingStep.CONNECT_GITHUB
                        ) {
                            onboardingStepFlow.value = OnboardingStep.SELECT_REPO
                            container.telemetryClient.recordEvent(
                                eventType = "onboarding_step",
                                message = "Onboarding moved to select_repo after auth",
                                context = mapOf("step" to "select_repo", "action" to "auth_success"),
                            )
                        }
                        loadRepositories(autoLaunchPickerIfNeeded = !isRefresh)
                    },
                    onFailure = { err ->
                        tapticEngine.play(FeedbackCue.NUDGE)
                        container.telemetryClient.recordError(
                            eventType = "auth_outcome",
                            message = err.localizedMessage ?: "Failed verifying GitHub profile.",
                            throwable = err,
                            context = mapOf(
                                "method" to "firebase_github",
                                "outcome" to "profile_verification_error",
                                "is_refresh" to isRefresh,
                            ),
                        )
                        githubAuthFlow.value = FirebaseGitHubAuthUiState(
                            errorMessage = err.localizedMessage ?: "Failed verifying GitHub profile.",
                        )
                    },
                )
            }

            is GitHubAuthOutcome.AccountCollision -> {
                tapticEngine.play(FeedbackCue.NUDGE)
                container.telemetryClient.recordEvent(
                    eventType = "auth_outcome",
                    level = "warn",
                    message = "GitHub OAuth encountered account collision",
                    context = mapOf(
                        "method" to "firebase_github",
                        "outcome" to "collision",
                        "has_signed_in_user" to outcome.hasSignedInFirebaseUser,
                    ),
                )
                githubAuthFlow.value = FirebaseGitHubAuthUiState(
                    collisionEmail = outcome.email.orEmpty(),
                    collisionMessage = outcome.message,
                    hasSignedInFirebaseUser = outcome.hasSignedInFirebaseUser,
                )
            }

            is GitHubAuthOutcome.Cancelled -> {
                tapticEngine.play(FeedbackCue.UNDO)
                container.telemetryClient.recordEvent(
                    eventType = "auth_outcome",
                    level = "info",
                    message = "GitHub OAuth cancelled by user",
                    context = mapOf(
                        "method" to "firebase_github",
                        "outcome" to "cancelled",
                        "is_refresh" to isRefresh,
                    ),
                )
                githubAuthFlow.value = FirebaseGitHubAuthUiState(
                    noticeMessage = "GitHub sign-in was cancelled. Tap below to try again.",
                )
            }

            is GitHubAuthOutcome.Unavailable -> {
                reportGitHubAuthUnavailable(
                    reasonCode = outcome.reasonCode,
                    isRefresh = isRefresh,
                    message = outcome.message,
                )
            }

            is GitHubAuthOutcome.Error -> {
                tapticEngine.play(FeedbackCue.NUDGE)
                container.telemetryClient.recordError(
                    eventType = "auth_outcome",
                    message = outcome.message,
                    context = mapOf(
                        "method" to "firebase_github",
                        "outcome" to "error",
                        "is_refresh" to isRefresh,
                    ),
                )
                githubAuthFlow.value = FirebaseGitHubAuthUiState(errorMessage = outcome.message)
            }
        }
    }

    fun signInWithPat(token: String) {
        val trimmed = token.trim()
        if (trimmed.isEmpty()) {
            tapticEngine.play(FeedbackCue.NUDGE)
            val msg = "Enter a valid GitHub Personal Access Token."
            container.telemetryClient.recordError(
                eventType = "auth_outcome",
                message = msg,
                level = "warn",
                context = mapOf("method" to "pat", "outcome" to "empty_token"),
            )
            patErrorFlow.value = msg
            return
        }
        if (!NetworkMonitor.isOnline(app)) {
            tapticEngine.play(FeedbackCue.NUDGE)
            val msg = "No internet connection. Connect to verify your Personal Access Token."
            container.telemetryClient.recordError(
                eventType = "auth_error",
                message = msg,
                level = "warn",
                context = mapOf("method" to "pat", "reason" to "offline"),
            )
            patErrorFlow.value = msg
            return
        }
        container.telemetryClient.recordEvent(
            eventType = "auth_started",
            message = "GitHub PAT sign-in started",
            context = mapOf(
                "method" to "pat",
                "is_onboarding" to isOnboardingActiveFlow.value,
            ),
        )
        viewModelScope.launch {
            isValidatingPatFlow.value = true
            patErrorFlow.value = ""
            try {
                val res = container.gitHubRepository.signInWithPat(trimmed)
                res.fold(
                    onSuccess = {
                        tapticEngine.play(FeedbackCue.SEAL)
                        container.syncOrchestrator.clearAuthExpired()
                        githubAuthFlow.value = FirebaseGitHubAuthUiState()
                        container.telemetryClient.recordEvent(
                            eventType = "auth_outcome",
                            message = "GitHub PAT sign-in succeeded",
                            context = mapOf(
                                "method" to "pat",
                                "outcome" to "success",
                                "is_onboarding" to isOnboardingActiveFlow.value,
                            ),
                        )
                        if (isOnboardingActiveFlow.value &&
                            onboardingStepFlow.value == OnboardingStep.CONNECT_GITHUB
                        ) {
                            onboardingStepFlow.value = OnboardingStep.SELECT_REPO
                            container.telemetryClient.recordEvent(
                                eventType = "onboarding_step",
                                message = "Onboarding moved to select_repo after PAT auth",
                                context = mapOf("step" to "select_repo", "action" to "pat_success"),
                            )
                        }
                        loadRepositories()
                    },
                    onFailure = { err ->
                        tapticEngine.play(FeedbackCue.NUDGE)
                        container.telemetryClient.recordError(
                            eventType = "auth_outcome",
                            message = err.localizedMessage ?: "Invalid GitHub Personal Access Token.",
                            throwable = err,
                            context = mapOf(
                                "method" to "pat",
                                "outcome" to "error",
                            ),
                            explicitSecrets = listOfNotNull(trimmed.takeIf { it.isNotBlank() }),
                        )
                        patErrorFlow.value = err.localizedMessage ?: "Invalid GitHub Personal Access Token."
                    },
                )
            } catch (ce: CancellationException) {
                throw ce
            } catch (err: Throwable) {
                tapticEngine.play(FeedbackCue.NUDGE)
                val msg = err.localizedMessage ?: "Failed verifying Personal Access Token."
                container.telemetryClient.recordError(
                    eventType = "auth_outcome",
                    message = msg,
                    throwable = err,
                    context = mapOf("method" to "pat", "outcome" to "exception"),
                    explicitSecrets = listOfNotNull(trimmed.takeIf { it.isNotBlank() }),
                )
                patErrorFlow.value = msg
            } finally {
                isValidatingPatFlow.value = false
            }
        }
    }

    fun signOutGitHub() {
        tapticEngine.play(FeedbackCue.UNDO)
        repoValidationJob?.cancel()
        viewModelScope.launch {
            container.firebaseGitHubAuthManager.signOut()
            container.gitHubRepository.signOut()
            container.preferences.setMasterEnabled(false)
            SyncScheduler.cancelAllSyncWork(app)
            container.syncOrchestrator.clearAuthExpired()
            reposFlow.value = emptyList()
            githubAuthFlow.value = FirebaseGitHubAuthUiState()
            installationStateFlow.value = GitHubInstallationUiState()
            repoValidationFlow.value = RepoValidationState.Idle
            cloneDraftFlow.value = cloneDraftFlow.value.copy(selectedRepo = null)
            if (isOnboardingActiveFlow.value && onboardingStepFlow.value.index > OnboardingStep.CONNECT_GITHUB.index) {
                onboardingStepFlow.value = OnboardingStep.CONNECT_GITHUB
            }
        }
    }

    fun loadRepositories(autoLaunchPickerIfNeeded: Boolean = false) {
        viewModelScope.launch {
            val settings = container.preferences.currentSettings()
            if (!settings.isSignedIn) return@launch
            if (!NetworkMonitor.isOnline(app)) {
                tapticEngine.play(FeedbackCue.NUDGE)
                val msg = "Device is offline. Connect to the internet to load repositories."
                container.telemetryClient.recordError(
                    eventType = "repo_load_failed",
                    message = msg,
                    level = "warn",
                    context = mapOf("reason" to "offline", "is_onboarding" to isOnboardingActiveFlow.value),
                )
                repoErrorFlow.value = msg
                return@launch
            }
            isLoadingReposFlow.value = true
            repoErrorFlow.value = ""
            try {
                val res = container.gitHubRepository.fetchAuthorizedRepositories(
                    token = settings.accessToken,
                    authMethod = settings.authMethod,
                )

                when (res) {
                    is AuthorizedReposResult.GitHubAppAuthorized -> {
                        container.syncOrchestrator.clearAuthExpired()
                        installationStateFlow.value = GitHubInstallationUiState(
                            needsGitHubInstallation = false,
                            isOAuthAppMisconfigured = false,
                            appSlug = res.appSlug,
                            manageUrl = res.manageUrl,
                            repositorySelection = res.repositorySelection,
                            contentsPermission = res.contentsPermission,
                        )
                        reposFlow.value = res.repos
                        if (res.repos.size == 1) {
                            val singleRepo = res.repos.first()
                            cloneDraftFlow.value = cloneDraftFlow.value.copy(selectedRepo = singleRepo)
                            validateSelectedRepo(singleRepo, res.contentsPermission)
                        } else {
                            val currentSelected = cloneDraftFlow.value.selectedRepo
                            if (currentSelected != null && res.repos.none { it.id == currentSelected.id }) {
                                cloneDraftFlow.value = cloneDraftFlow.value.copy(selectedRepo = null)
                                repoValidationFlow.value = RepoValidationState.Idle
                            }
                        }
                    }

                    is AuthorizedReposResult.NeedsGitHubAppInstallation -> {
                        container.syncOrchestrator.clearAuthExpired()
                        reposFlow.value = emptyList()
                        cloneDraftFlow.value = cloneDraftFlow.value.copy(selectedRepo = null)
                        repoValidationFlow.value = RepoValidationState.Idle
                        installationStateFlow.value = GitHubInstallationUiState(
                            needsGitHubInstallation = true,
                            isOAuthAppMisconfigured = false,
                            appSlug = res.appSlug,
                            manageUrl = res.manageUrl,
                        )
                        if (autoLaunchPickerIfNeeded) {
                            _openRepoPickerEvents.tryEmit(uiState.value.githubRepoSelectionUrl)
                        }
                    }

                    is AuthorizedReposResult.PatAuthorized -> {
                        container.syncOrchestrator.clearAuthExpired()
                        installationStateFlow.value = GitHubInstallationUiState()
                        reposFlow.value = res.repos
                        if (res.repos.isEmpty()) {
                            tapticEngine.play(FeedbackCue.NUDGE)
                            val msg = "No repositories found for this token. Ensure your token has Contents (Read & Write) access to your vault repository."
                            container.telemetryClient.recordError(
                                eventType = "repo_load_failed",
                                message = msg,
                                level = "warn",
                                context = mapOf("reason" to "empty_pat_repos"),
                            )
                            repoErrorFlow.value = msg
                        } else if (res.repos.size == 1) {
                            val singleRepo = res.repos.first()
                            cloneDraftFlow.value = cloneDraftFlow.value.copy(selectedRepo = singleRepo)
                            validateSelectedRepo(singleRepo)
                        }
                    }

                    is AuthorizedReposResult.OAuthAppMisconfigured -> {
                        tapticEngine.play(FeedbackCue.NUDGE)
                        container.telemetryClient.recordError(
                            eventType = "repo_load_failed",
                            message = res.message,
                            context = mapOf("reason" to "oauth_misconfigured"),
                        )
                        reposFlow.value = emptyList()
                        cloneDraftFlow.value = cloneDraftFlow.value.copy(selectedRepo = null)
                        repoValidationFlow.value = RepoValidationState.Idle
                        installationStateFlow.value = GitHubInstallationUiState(
                            isOAuthAppMisconfigured = true,
                        )
                        repoErrorFlow.value = res.message
                    }

                    is AuthorizedReposResult.Unauthorized -> {
                        tapticEngine.play(FeedbackCue.NUDGE)
                        container.telemetryClient.recordError(
                            eventType = "repo_load_failed",
                            message = "GitHub token expired (401) while loading repositories",
                            level = "warn",
                            context = mapOf("reason" to "unauthorized"),
                        )
                        container.syncOrchestrator.markAuthExpired()
                    }

                    is AuthorizedReposResult.Error -> {
                        tapticEngine.play(FeedbackCue.NUDGE)
                        container.telemetryClient.recordError(
                            eventType = "repo_load_failed",
                            message = res.message,
                            context = mapOf("reason" to "api_error"),
                        )
                        repoErrorFlow.value = res.message
                    }
                }
            } catch (ce: CancellationException) {
                throw ce
            } catch (err: Throwable) {
                tapticEngine.play(FeedbackCue.NUDGE)
                val msg = err.localizedMessage ?: "Failed loading GitHub repositories."
                container.telemetryClient.recordError(
                    eventType = "repo_load_failed",
                    message = msg,
                    throwable = err,
                    context = mapOf("reason" to "exception"),
                )
                repoErrorFlow.value = msg
            } finally {
                isLoadingReposFlow.value = false
            }
        }
    }

    fun updateRepoSearchQuery(query: String) {
        repoSearchFlow.value = query
    }

    fun setWatcherEnabled(enabled: Boolean) {
        tapticEngine.playToggle(enabled)
        viewModelScope.launch {
            container.preferences.setWatcherEnabled(enabled)
            val updated = container.preferences.currentSettings()
            SyncScheduler.updateAllSchedules(app, updated)
        }
    }

    fun setSoundEffectsEnabled(enabled: Boolean) {
        tapticEngine.updateSettingsImmediate(soundEnabled = enabled)
        tapticEngine.playToggle(enabled)
        viewModelScope.launch {
            container.preferences.setSoundEffectsEnabled(enabled)
        }
    }

    fun setHapticsEnabled(enabled: Boolean) {
        tapticEngine.updateSettingsImmediate(hapticsEnabled = enabled)
        tapticEngine.playToggle(enabled)
        viewModelScope.launch {
            container.preferences.setHapticsEnabled(enabled)
        }
    }

    fun clearSyncLogs() {
        tapticEngine.play(FeedbackCue.UNDO)
        viewModelScope.launch { container.dao.clearSyncLogs() }
    }

    private data class Quad<A, B, C, D>(val first: A, val second: B, val third: C, val fourth: D)
    private data class Penta<A, B, C, D, E>(
        val first: A,
        val second: B,
        val third: C,
        val fourth: D,
        val fifth: E,
    )
    private data class Hexa<A, B, C, D, E, F>(
        val first: A,
        val second: B,
        val third: C,
        val fourth: D,
        val fifth: E,
        val sixth: F,
    )

    companion object {
        fun factory(application: Application): ViewModelProvider.Factory = object : ViewModelProvider.Factory {
            @Suppress("UNCHECKED_CAST")
            override fun <T : androidx.lifecycle.ViewModel> create(modelClass: Class<T>): T = ObsyncViewModel(application) as T
        }
    }
}

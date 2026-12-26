package com.hypr.obsync.testing

import android.app.Activity
import android.app.Application
import android.net.Uri
import com.hypr.obsync.AppContainer
import com.hypr.obsync.auth.GitHubAuthOutcome
import com.hypr.obsync.auth.GitHubOAuthManager
import com.hypr.obsync.auth.TokenProvider
import com.hypr.obsync.data.feedback.FeedbackDiagnostics
import com.hypr.obsync.data.feedback.FeedbackRepository
import com.hypr.obsync.data.feedback.FeedbackSubmitResult
import com.hypr.obsync.data.feedback.FeedbackType
import com.hypr.obsync.data.github.AuthorizedReposResult
import com.hypr.obsync.data.github.GitHubRepoDto
import com.hypr.obsync.data.github.GitHubRepository
import com.hypr.obsync.data.github.GitHubUserDto
import com.hypr.obsync.data.github.RemoteCommitCheckResult
import com.hypr.obsync.data.github.RepoValidationResult
import com.hypr.obsync.data.local.AppSwitchHabitEntity
import com.hypr.obsync.data.local.ConflictSnapshotEntity
import com.hypr.obsync.data.local.ConflictSnapshotRepository
import com.hypr.obsync.data.local.ObsyncDao
import com.hypr.obsync.data.local.ObsyncDatabase
import com.hypr.obsync.data.local.SyncLogEntity
import com.hypr.obsync.data.local.TelemetryDao
import com.hypr.obsync.data.local.TelemetryEventEntity
import com.hypr.obsync.data.local.TimingModelStateEntity
import com.hypr.obsync.data.local.TimingRepository
import com.hypr.obsync.data.local.TimingTransitionEntity
import com.hypr.obsync.data.local.VaultEntity
import com.hypr.obsync.data.prefs.AuthMethod
import com.hypr.obsync.data.prefs.ObsyncPreferences
import com.hypr.obsync.data.prefs.ObsyncSettings
import com.hypr.obsync.data.prefs.ThemeMode
import com.hypr.obsync.data.prefs.TimingPreset
import com.hypr.obsync.engine.LocalFolderConflictScanner
import com.hypr.obsync.feedback.FeedbackCue
import com.hypr.obsync.feedback.TapticSoundEngine
import com.hypr.obsync.git.GitBinaryManager
import com.hypr.obsync.git.GitCommandResult
import com.hypr.obsync.git.GitSyncResult
import com.hypr.obsync.git.NativeGitExecutor
import com.hypr.obsync.git.ObsyncGitEngine
import com.hypr.obsync.git.SyncPhase
import com.hypr.obsync.git.VaultMaintenanceEngine
import com.hypr.obsync.sync.ObsidianWatcherCoordinator
import com.hypr.obsync.sync.SyncOrchestrator
import com.hypr.obsync.sync.dispatch.BackgroundSyncDispatcher
import com.hypr.obsync.sync.dispatch.DispatcherStrategyKind
import com.hypr.obsync.sync.dispatch.TransferDispatchResult
import com.hypr.obsync.sync.dispatch.TransferKind
import com.hypr.obsync.sync.timing.AdaptiveTimingStore
import com.hypr.obsync.sync.timing.EnvironmentPosture
import com.hypr.obsync.sync.timing.EnvironmentPostureProvider
import com.hypr.obsync.sync.timing.ProcessHealthMonitor
import com.hypr.obsync.sync.timing.VaultDirtyTracker
import com.hypr.obsync.telemetry.TelemetryClient
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import java.io.File

class FakeObsyncPreferences(initial: ObsyncSettings = ObsyncSettings()) : ObsyncPreferences {
    val state = MutableStateFlow(initial)
    var storedRefreshToken: String = ""
    override val settingsFlow: Flow<ObsyncSettings> = state

    override suspend fun currentSettings(): ObsyncSettings = state.value

    override suspend fun saveGitHubAuth(
        token: String,
        method: AuthMethod,
        username: String,
        displayName: String,
        email: String,
        avatarUrl: String,
        refreshToken: String,
        tokenExpiresAt: Long,
    ): Boolean {
        state.value = state.value.copy(
            accessToken = token,
            authMethod = method,
            githubUsername = username,
            githubDisplayName = displayName,
            githubEmail = email,
            githubAvatarUrl = avatarUrl,
            tokenExpiresAt = tokenExpiresAt,
            authExpired = false,
        )
        storedRefreshToken = refreshToken
        return true
    }

    override suspend fun getRefreshToken(): String = storedRefreshToken

    override suspend fun saveGitHubInstallationMetadata(appSlug: String, manageUrl: String) {
        state.value = state.value.copy(
            githubAppSlug = appSlug.ifBlank { state.value.githubAppSlug },
            installationManageUrl = manageUrl.ifBlank { state.value.installationManageUrl },
        )
    }

    override suspend fun setAuthExpired(expired: Boolean) {
        state.value = state.value.copy(authExpired = expired)
    }

    override suspend fun clearGitHubAuth() {
        state.value = state.value.copy(
            accessToken = "",
            authMethod = AuthMethod.NONE,
            githubUsername = "",
            githubDisplayName = "",
            githubEmail = "",
            githubAvatarUrl = "",
            tokenExpiresAt = 0L,
            installationManageUrl = "",
            remoteCommitEtag = "",
            lastRemoteCheckTimestamp = 0L,
            authExpired = false,
        )
        storedRefreshToken = ""
    }

    override suspend fun setMasterEnabled(enabled: Boolean) {
        state.value = state.value.copy(masterEnabled = enabled)
    }

    override suspend fun setWatcherEnabled(enabled: Boolean) {
        state.value = state.value.copy(watcherEnabled = enabled)
    }

    override suspend fun updateRemoteCheck(etag: String?, timestamp: Long, boundCommitSha: String?) {
        state.value = state.value.copy(
            remoteCommitEtag = when {
                etag == null -> state.value.remoteCommitEtag
                etag.isBlank() -> ""
                else -> etag
            },
            etagBoundCommitSha = when {
                boundCommitSha == null -> state.value.etagBoundCommitSha
                boundCommitSha.isBlank() -> ""
                else -> boundCommitSha
            },
            lastRemoteCheckTimestamp = timestamp,
        )
    }

    override suspend fun updatePrefetchState(sha: String, timestamp: Long) {
        state.value = state.value.copy(
            lastPrefetchSha = sha,
            lastPrefetchTimestamp = timestamp,
        )
    }

    override suspend fun clearRemoteCheck() {
        state.value = state.value.copy(
            remoteCommitEtag = "",
            etagBoundCommitSha = "",
            lastRemoteCheckTimestamp = 0L,
            lastPrefetchSha = "",
            lastPrefetchTimestamp = 0L,
        )
    }

    override suspend fun setTimingPreset(preset: TimingPreset) {
        state.value = state.value.copy(timingPreset = preset)
    }

    override suspend fun updateProcessKillInfo(count: Int, reason: String, timestamp: Long) {
        state.value = state.value.copy(
            lastProcessKillCount = count,
            lastProcessKillReason = reason,
            lastProcessKillTimestamp = timestamp,
        )
    }

    override suspend fun setOnboardingCompleted(completed: Boolean) {
        state.value = state.value.copy(
            onboardingCompleted = completed,
            onboardingInProgress = if (completed) false else state.value.onboardingInProgress,
        )
    }

    override suspend fun setOnboardingInProgress(inProgress: Boolean) {
        state.value = state.value.copy(onboardingInProgress = inProgress)
    }

    override suspend fun setSoundEffectsEnabled(enabled: Boolean) {
        state.value = state.value.copy(soundEffectsEnabled = enabled)
    }

    override suspend fun setHapticsEnabled(enabled: Boolean) {
        state.value = state.value.copy(hapticsEnabled = enabled)
    }

    override suspend fun setThemeMode(mode: ThemeMode) {
        state.value = state.value.copy(themeMode = mode)
    }

    override suspend fun setPreferRebase(enabled: Boolean) {
        state.value = state.value.copy(preferRebase = enabled)
    }

    override suspend fun setAutoNormalizeLineEndings(enabled: Boolean) {
        state.value = state.value.copy(autoNormalizeLineEndings = enabled)
    }

    override suspend fun getOrCreateTelemetryInstallId(): String = "test-install-id"

    private var pendingOAuthState: Pair<String, Long>? = null

    override suspend fun savePendingOAuthState(state: String, createdAtMs: Long) {
        pendingOAuthState = if (state.isBlank()) null else (state to createdAtMs)
    }

    override suspend fun consumePendingOAuthState(): Pair<String, Long>? {
        val current = pendingOAuthState
        pendingOAuthState = null
        return current
    }
}

class FakeObsyncDao(initialVault: VaultEntity? = null) : ObsyncDao {
    val vault = MutableStateFlow(initialVault)
    val logs = MutableStateFlow<List<SyncLogEntity>>(emptyList())

    override fun observeActiveVault(): Flow<VaultEntity?> = vault

    override suspend fun getActiveVault(): VaultEntity? = vault.value

    override suspend fun upsertVault(vault: VaultEntity) {
        this.vault.value = vault
    }

    override suspend fun clearActiveVault() {
        vault.value = null
    }

    override fun observeSyncLogs(): Flow<List<SyncLogEntity>> = logs

    override suspend fun insertSyncLog(log: SyncLogEntity) {
        logs.value = logs.value + log
    }

    override suspend fun pruneSyncLogs(keep: Int) {
        val current = logs.value
        if (current.size > keep) {
            logs.value = current.takeLast(keep)
        }
    }

    override suspend fun clearSyncLogs() {
        logs.value = emptyList()
    }
}

class FakeTelemetryDao : TelemetryDao {
    private val events = mutableListOf<TelemetryEventEntity>()
    private var nextId = 1L

    override suspend fun insert(event: TelemetryEventEntity): Long {
        val stored = event.copy(id = nextId++)
        events += stored
        return stored.id
    }

    override suspend fun getBatch(limit: Int): List<TelemetryEventEntity> = events.take(limit)

    override suspend fun deleteByIds(ids: List<Long>) {
        events.removeAll { it.id in ids }
    }

    override suspend fun incrementRetryCount(ids: List<Long>) = Unit

    override suspend fun count(): Int = events.size

    override suspend fun pruneOldest(excess: Int) {
        repeat(excess.coerceAtLeast(0)) { events.removeFirstOrNull() }
    }
}

class FakeGitHubRepository : GitHubRepository {
    var patResult: Result<GitHubUserDto> =
        Result.failure(IllegalStateException("PAT result not configured"))
    var authorizedReposResult: AuthorizedReposResult = AuthorizedReposResult.PatAuthorized(emptyList())
    var lastPatToken: String? = null
    var signOutCount = 0

    override suspend fun completeOAuthSignIn(
        token: String,
        refreshToken: String,
        expiresInSeconds: Long,
        fallbackEmail: String?,
        fallbackName: String?,
        fallbackAvatar: String?,
    ): Result<GitHubUserDto> = Result.failure(IllegalStateException("Not used in unit tests"))

    override suspend fun signInWithPat(token: String): Result<GitHubUserDto> {
        lastPatToken = token
        return patResult
    }

    override suspend fun fetchAuthorizedRepositories(
        token: String,
        authMethod: AuthMethod,
    ): AuthorizedReposResult = authorizedReposResult

    override suspend fun validateRepository(
        token: String,
        repo: GitHubRepoDto,
        installationContentsPerm: String,
    ): RepoValidationResult = RepoValidationResult.Invalid("Not used in unit tests")

    override suspend fun checkRemoteHeadCommit(
        token: String,
        owner: String,
        repo: String,
        branch: String,
        cachedEtag: String,
    ): RemoteCommitCheckResult = RemoteCommitCheckResult.NotModified

    override suspend fun signOut() {
        signOutCount++
    }
}

class FakeSyncOrchestrator : SyncOrchestrator {
    override val activeSyncPhase = MutableStateFlow<SyncPhase?>(null)
    override val isAuthExpired = MutableStateFlow(false)
    val clearedAuthExpired = mutableListOf<Unit>()
    var refreshPendingCountCalls = 0
    var remoteCheckCalls = 0
    var remoteCheckResult = false

    override fun setExternalPhase(phase: SyncPhase?) {
        activeSyncPhase.value = phase
    }

    override fun clearAuthExpired() {
        clearedAuthExpired += Unit
        isAuthExpired.value = false
    }

    override fun markAuthExpired() {
        isAuthExpired.value = true
    }

    override suspend fun performSync(
        trigger: com.hypr.obsync.data.local.SyncTrigger,
        showPillToast: Boolean,
    ): GitSyncResult = error("performSync is not faked")

    override suspend fun checkRemoteUpdatesAndPullIfNeeded(
        showPillToast: Boolean,
        pullIfChanged: Boolean,
    ): Boolean {
        remoteCheckCalls++
        return remoteCheckResult
    }

    override suspend fun refreshPendingCount() {
        refreshPendingCountCalls++
    }
}

class FakeGitHubOAuthManager : GitHubOAuthManager {
    var signInCount = 0
    var signOutCount = 0
    var refreshResult: Result<String> = Result.success("refreshed-token")

    override fun beginSignIn(activity: Activity) {
        signInCount++
    }

    override suspend fun handleRedirect(uri: Uri): GitHubAuthOutcome? = null

    override suspend fun refreshAccessToken(): Result<String> = refreshResult

    override suspend fun signOut() {
        signOutCount++
    }
}

class FakeTapticSoundEngine : TapticSoundEngine {
    val playedCues = mutableListOf<FeedbackCue>()
    val toggles = mutableListOf<Boolean>()

    override fun updateSettingsImmediate(soundEnabled: Boolean?, hapticsEnabled: Boolean?) = Unit

    override fun play(cue: FeedbackCue, allowHaptics: Boolean) {
        playedCues += cue
    }

    override fun playToggle(checked: Boolean) {
        toggles += checked
    }

    override fun release() = Unit
}

class FakeNativeGitExecutor : NativeGitExecutor {
    val commands = mutableListOf<List<String>>()

    override suspend fun run(
        workingDir: File?,
        args: List<String>,
        token: String,
        authorName: String,
        authorEmail: String,
        customBinaryPath: String,
        timeoutSeconds: Long,
        onStderrProgress: ((String) -> Unit)?,
    ): GitCommandResult {
        commands += args
        return GitCommandResult(
            exitCode = 1,
            stdout = "",
            stderr = "Native git is not available in unit tests",
            commandDisplay = "git ${args.joinToString(" ")}",
        )
    }
}

class FakeTimingRepository : TimingRepository {
    val habits = MutableStateFlow<List<AppSwitchHabitEntity>>(emptyList())
    val modelState = MutableStateFlow<TimingModelStateEntity?>(TimingModelStateEntity())
    val transitions = MutableStateFlow<List<TimingTransitionEntity>>(emptyList())

    override val habitsFlow: Flow<List<AppSwitchHabitEntity>> = habits
    override val modelStateFlow: Flow<TimingModelStateEntity?> = modelState
    override val recentTransitionsFlow: Flow<List<TimingTransitionEntity>> = transitions

    override suspend fun getHabit(packageName: String): AppSwitchHabitEntity? = habits.value.firstOrNull { it.packageName == packageName }

    override suspend fun getAllHabits(): List<AppSwitchHabitEntity> = habits.value

    override suspend fun upsertHabit(habit: AppSwitchHabitEntity) {
        habits.value = habits.value.filterNot { it.packageName == habit.packageName } + habit
    }

    override suspend fun getModelState(): TimingModelStateEntity? = modelState.value

    override suspend fun upsertModelState(state: TimingModelStateEntity) {
        modelState.value = state
    }

    override suspend fun recordTransition(transition: TimingTransitionEntity, maxKeep: Int) {
        transitions.value = (transitions.value + transition).takeLast(maxKeep.coerceAtLeast(1))
    }

    override suspend fun clearAll() {
        habits.value = emptyList()
        modelState.value = TimingModelStateEntity()
        transitions.value = emptyList()
    }
}

class FakeBackgroundSyncDispatcher(
    private val strategy: DispatcherStrategyKind = DispatcherStrategyKind.WORK_MANAGER_EXPEDITED,
) : BackgroundSyncDispatcher {
    val userTransfers = mutableListOf<TransferKind>()
    val deferredPushes = mutableListOf<Long>()
    var cancelledDeferredPushes = 0

    override fun userInitiatedStrategyKind(): DispatcherStrategyKind = strategy

    override fun dispatchUserInitiatedTransfer(kind: TransferKind): TransferDispatchResult {
        userTransfers += kind
        return TransferDispatchResult(strategy = strategy, scheduled = true)
    }

    override fun dispatchDeferredPush(
        delayMs: Long,
        reason: String,
        checkStatusFirst: Boolean,
        dirtyGeneration: Long,
    ): TransferDispatchResult {
        deferredPushes += delayMs
        return TransferDispatchResult(
            strategy = DispatcherStrategyKind.WORK_MANAGER_EXPEDITED,
            scheduled = true,
        )
    }

    override fun cancelDeferredPush() {
        cancelledDeferredPushes++
    }
}

class FakeConflictSnapshotRepository : ConflictSnapshotRepository {
    private val snapshots = MutableStateFlow<List<ConflictSnapshotEntity>>(emptyList())
    private var nextId = 1L

    override val allSnapshots: Flow<List<ConflictSnapshotEntity>> = snapshots
    override val pendingReview: Flow<List<ConflictSnapshotEntity>> = snapshots

    override suspend fun getById(id: Long): ConflictSnapshotEntity? = snapshots.value.firstOrNull { it.id == id }

    override suspend fun recordSnapshot(snapshot: ConflictSnapshotEntity): Long {
        val id = if (snapshot.id > 0L) snapshot.id else nextId++
        snapshots.value = snapshots.value.filterNot { it.id == id } + snapshot.copy(id = id)
        return id
    }

    override suspend fun markResolved(
        id: Long,
        strategyLabel: String,
        summary: String,
        resolvedContent: String,
    ) {
        snapshots.value = snapshots.value.map {
            if (it.id == id) {
                it.copy(
                    status = "MANUALLY_RESOLVED",
                    strategyLabel = strategyLabel,
                    summary = summary,
                    resolvedContent = resolvedContent,
                    resolvedAtMs = System.currentTimeMillis(),
                    canUndo = true,
                )
            } else {
                it
            }
        }
    }

    override suspend fun markUndone(id: Long, status: String, summary: String) {
        snapshots.value = snapshots.value.map {
            if (it.id == id) {
                it.copy(status = status, summary = summary, undoneAtMs = System.currentTimeMillis())
            } else {
                it
            }
        }
    }

    override suspend fun deleteById(id: Long) {
        snapshots.value = snapshots.value.filterNot { it.id == id }
    }

    override suspend fun clearAll() {
        snapshots.value = emptyList()
    }
}

class FakeAppContainer(application: Application) : AppContainer {
    val fakePreferences = FakeObsyncPreferences()
    val fakeDao = FakeObsyncDao()
    val fakeConflictSnapshotRepository = FakeConflictSnapshotRepository()
    val fakeTimingRepository = FakeTimingRepository()
    val fakeTapticSoundEngine = FakeTapticSoundEngine()
    val fakeGitHubRepository = FakeGitHubRepository()
    val fakeSyncOrchestrator = FakeSyncOrchestrator()
    val fakeGitHubOAuthManager = FakeGitHubOAuthManager()
    val fakeFeedbackRepository = FakeFeedbackRepository()
    val fakeGitExecutor = FakeNativeGitExecutor()
    val fakeBackgroundSyncDispatcher = FakeBackgroundSyncDispatcher()

    override val preferences: ObsyncPreferences = fakePreferences
    override val tapticSoundEngine: TapticSoundEngine = fakeTapticSoundEngine
    override val database: ObsyncDatabase
        get() = error("Database is not available in unit tests")
    override val dao: ObsyncDao = fakeDao
    override val conflictSnapshotRepository: ConflictSnapshotRepository = fakeConflictSnapshotRepository
    override val localFolderScanner = LocalFolderConflictScanner(application, fakeConflictSnapshotRepository)
    override val timingRepository: TimingRepository = fakeTimingRepository
    override val timingStore = AdaptiveTimingStore(fakeTimingRepository)
    override val dirtyTracker = VaultDirtyTracker()
    override val postureProvider: EnvironmentPostureProvider = object : EnvironmentPostureProvider {
        override fun currentPosture(): EnvironmentPosture = EnvironmentPosture()
    }
    override val processHealthMonitor = ProcessHealthMonitor(application)
    override val backgroundSyncDispatcher: BackgroundSyncDispatcher = fakeBackgroundSyncDispatcher
    override val telemetryClient = TelemetryClient(application, FakeTelemetryDao())
    override val binaryManager = GitBinaryManager(application)
    override val gitExecutor: NativeGitExecutor = fakeGitExecutor
    override val gitEngine = ObsyncGitEngine(application, fakeGitExecutor)
    override val maintenanceEngine = VaultMaintenanceEngine(fakeGitExecutor)
    override val gitHubRepository: GitHubRepository = fakeGitHubRepository
    override val gitHubOAuthManager: GitHubOAuthManager = fakeGitHubOAuthManager
    override val feedbackRepository: FeedbackRepository = fakeFeedbackRepository
    override val tokenProvider: TokenProvider = TokenProvider { fakePreferences.currentSettings().accessToken }
    override val syncOrchestrator: SyncOrchestrator = fakeSyncOrchestrator
    override val obsidianWatcher = ObsidianWatcherCoordinator(
        context = application,
        syncOrchestrator = fakeSyncOrchestrator,
        dirtyTracker = dirtyTracker,
        postureProvider = postureProvider,
        timingStore = timingStore,
        backgroundSyncDispatcher = backgroundSyncDispatcher,
    )
}

class FakeFeedbackRepository : FeedbackRepository {
    override var isConfigured: Boolean = true
    var nextResult: FeedbackSubmitResult = FeedbackSubmitResult.Success
    val submissions = mutableListOf<Triple<FeedbackType, String, String>>()
    var lastDiagnostics: FeedbackDiagnostics? = null

    override suspend fun submit(
        type: FeedbackType,
        title: String,
        description: String,
        diagnostics: FeedbackDiagnostics?,
    ): FeedbackSubmitResult {
        submissions += Triple(type, title, description)
        lastDiagnostics = diagnostics
        return nextResult
    }
}

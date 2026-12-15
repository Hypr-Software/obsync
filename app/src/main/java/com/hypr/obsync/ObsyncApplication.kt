package com.hypr.obsync

import android.app.Application
import com.hypr.obsync.auth.DefaultTokenProvider
import com.hypr.obsync.auth.GitHubOAuthManager
import com.hypr.obsync.auth.TokenProvider
import com.hypr.obsync.auth.createGitHubOAuthManager
import com.hypr.obsync.data.feedback.DefaultFeedbackRepository
import com.hypr.obsync.data.feedback.FeedbackRepository
import com.hypr.obsync.data.github.DefaultGitHubRepository
import com.hypr.obsync.data.github.GitHubRepository
import com.hypr.obsync.data.local.ConflictSnapshotRepository
import com.hypr.obsync.data.local.ObsyncDao
import com.hypr.obsync.data.local.ObsyncDatabase
import com.hypr.obsync.data.local.RoomConflictSnapshotRepository
import com.hypr.obsync.data.local.RoomTimingRepository
import com.hypr.obsync.data.local.TimingRepository
import com.hypr.obsync.data.prefs.DataStoreObsyncPreferences
import com.hypr.obsync.data.prefs.ObsyncPreferences
import com.hypr.obsync.engine.LocalFolderConflictScanner
import com.hypr.obsync.feedback.DefaultTapticSoundEngine
import com.hypr.obsync.feedback.TapticSoundEngine
import com.hypr.obsync.git.GitBinaryManager
import com.hypr.obsync.git.NativeGitExecutor
import com.hypr.obsync.git.ObsyncGitEngine
import com.hypr.obsync.git.ProcessNativeGitExecutor
import com.hypr.obsync.git.VaultMaintenanceEngine
import com.hypr.obsync.sync.DefaultSyncOrchestrator
import com.hypr.obsync.sync.ObsidianWatcherCoordinator
import com.hypr.obsync.sync.SyncOrchestrator
import com.hypr.obsync.sync.SyncScheduler
import com.hypr.obsync.sync.dispatch.BackgroundSyncDispatcher
import com.hypr.obsync.sync.timing.AdaptiveTimingStore
import com.hypr.obsync.sync.timing.AndroidEnvironmentPostureProvider
import com.hypr.obsync.sync.timing.EnvironmentPostureProvider
import com.hypr.obsync.sync.timing.ProcessHealthMonitor
import com.hypr.obsync.sync.timing.VaultDirtyTracker
import com.hypr.obsync.telemetry.CrashReporter
import com.hypr.obsync.telemetry.TelemetryClient
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

interface AppContainer {
    val preferences: ObsyncPreferences
    val tapticSoundEngine: TapticSoundEngine
    val database: ObsyncDatabase
    val dao: ObsyncDao
    val conflictSnapshotRepository: ConflictSnapshotRepository
    val localFolderScanner: LocalFolderConflictScanner
    val timingRepository: TimingRepository
    val timingStore: AdaptiveTimingStore
    val dirtyTracker: VaultDirtyTracker
    val postureProvider: EnvironmentPostureProvider
    val processHealthMonitor: ProcessHealthMonitor
    val backgroundSyncDispatcher: BackgroundSyncDispatcher
    val telemetryClient: TelemetryClient
    val binaryManager: GitBinaryManager
    val gitExecutor: NativeGitExecutor
    val gitEngine: ObsyncGitEngine
    val maintenanceEngine: VaultMaintenanceEngine
    val gitHubRepository: GitHubRepository
    val gitHubOAuthManager: GitHubOAuthManager
    val feedbackRepository: FeedbackRepository
    val tokenProvider: TokenProvider
    val syncOrchestrator: SyncOrchestrator
    val obsidianWatcher: ObsidianWatcherCoordinator
}

class DefaultAppContainer(application: Application) : AppContainer {
    private val app = application

    override val preferences: ObsyncPreferences by lazy { DataStoreObsyncPreferences(app) }
    override val tapticSoundEngine: TapticSoundEngine by lazy { DefaultTapticSoundEngine(app, preferences) }
    override val database: ObsyncDatabase by lazy { ObsyncDatabase.getInstance(app) }
    override val dao: ObsyncDao by lazy { database.obsyncDao() }
    override val conflictSnapshotRepository: ConflictSnapshotRepository by lazy {
        RoomConflictSnapshotRepository(database.conflictSnapshotDao())
    }
    override val localFolderScanner: LocalFolderConflictScanner by lazy {
        LocalFolderConflictScanner(app, conflictSnapshotRepository)
    }
    override val timingRepository: TimingRepository by lazy { RoomTimingRepository(database.timingDao()) }
    override val timingStore: AdaptiveTimingStore by lazy { AdaptiveTimingStore(timingRepository) }
    override val dirtyTracker: VaultDirtyTracker by lazy { VaultDirtyTracker() }
    override val postureProvider: EnvironmentPostureProvider by lazy { AndroidEnvironmentPostureProvider(app) }
    override val processHealthMonitor: ProcessHealthMonitor by lazy { ProcessHealthMonitor(app) }
    override val backgroundSyncDispatcher: BackgroundSyncDispatcher by lazy { BackgroundSyncDispatcher.create(app) }
    override val telemetryClient: TelemetryClient by lazy { TelemetryClient(app, database.telemetryDao()) }
    override val binaryManager: GitBinaryManager by lazy { GitBinaryManager(app) }
    override val gitExecutor: NativeGitExecutor by lazy { ProcessNativeGitExecutor(app, binaryManager, telemetryClient) }
    override val gitEngine: ObsyncGitEngine by lazy { ObsyncGitEngine(app, gitExecutor, conflictSnapshotRepository) }
    override val maintenanceEngine: VaultMaintenanceEngine by lazy { VaultMaintenanceEngine(gitExecutor) }
    override val gitHubRepository: GitHubRepository by lazy { DefaultGitHubRepository(app, preferences, telemetryClient) }
    override val gitHubOAuthManager: GitHubOAuthManager by lazy {
        createGitHubOAuthManager(app, preferences, gitHubRepository, telemetryClient)
    }
    override val feedbackRepository: FeedbackRepository by lazy { DefaultFeedbackRepository(context = app) }
    override val tokenProvider: TokenProvider by lazy { DefaultTokenProvider(preferences, gitHubOAuthManager) }
    override val syncOrchestrator: SyncOrchestrator by lazy {
        DefaultSyncOrchestrator(
            context = app,
            dao = dao,
            preferences = preferences,
            gitEngine = gitEngine,
            gitHubRepository = gitHubRepository,
            tokenProvider = tokenProvider,
            tapticEngine = tapticSoundEngine,
            telemetryClient = telemetryClient,
            dirtyTracker = dirtyTracker,
            postureProvider = postureProvider,
            timingStore = timingStore,
        )
    }
    override val obsidianWatcher: ObsidianWatcherCoordinator by lazy {
        ObsidianWatcherCoordinator(
            context = app,
            syncOrchestrator = syncOrchestrator,
            dirtyTracker = dirtyTracker,
            postureProvider = postureProvider,
            timingStore = timingStore,
            backgroundSyncDispatcher = backgroundSyncDispatcher,
        )
    }
}

class ObsyncApplication : Application() {
    lateinit var container: AppContainer
        private set

    private val appScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    override fun onCreate() {
        super.onCreate()
        CrashReporter.install(this)
        container = DefaultAppContainer(this)
        container.telemetryClient.initialize()
        appScope.launch {
            runCatching { container.binaryManager.ensureEnvironmentReady() }
                .onFailure { err ->
                    container.telemetryClient.recordError(
                        eventType = "git_binary_init_error",
                        message = err.localizedMessage ?: "Failed preparing native git environment",
                        throwable = err,
                    )
                }
            runCatching {
                container.timingStore.hydrate()
                val killSummary = container.processHealthMonitor.inspectRecentKills()
                container.preferences.updateProcessKillInfo(
                    count = killSummary.killCount,
                    reason = killSummary.primaryReason,
                    timestamp = killSummary.latestTimestampMs,
                )
            }.onFailure { err ->
                container.telemetryClient.recordError(
                    eventType = "timing_init_error",
                    message = err.localizedMessage ?: "Failed initializing timing intelligence",
                    throwable = err,
                )
            }
            runCatching {
                val settings = container.preferences.settingsFlow.first()
                val activeVault = container.dao.getActiveVault()
                container.obsidianWatcher.updateSettings(settings)
                container.obsidianWatcher.updateActiveVaultState(
                    hasVault = activeVault != null,
                    localPath = activeVault?.localPath.orEmpty(),
                    hasUnpushedCommits = activeVault?.hasUnpushedCommits == true,
                    lastCommitSha = activeVault?.lastCommitSha.orEmpty(),
                )
                SyncScheduler.updateAllSchedules(this@ObsyncApplication, settings)
            }.onFailure { err ->
                container.telemetryClient.recordError(
                    eventType = "scheduler_init_error",
                    message = err.localizedMessage ?: "Failed updating sync schedules on startup",
                    throwable = err,
                )
            }
        }
    }
}

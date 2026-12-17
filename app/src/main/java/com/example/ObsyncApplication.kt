package com.example

import android.app.Application
import com.example.auth.FirebaseGitHubAuthManager
import com.example.auth.createFirebaseGitHubAuthManager
import com.example.data.github.DefaultGitHubRepository
import com.example.data.github.GitHubRepository
import com.example.data.local.ObsyncDao
import com.example.data.local.ObsyncDatabase
import com.example.data.prefs.DataStoreObsyncPreferences
import com.example.data.prefs.ObsyncPreferences
import com.example.feedback.DefaultTapticSoundEngine
import com.example.feedback.TapticSoundEngine
import com.example.git.GitBinaryManager
import com.example.git.NativeGitExecutor
import com.example.git.ObsyncGitEngine
import com.example.git.ProcessNativeGitExecutor
import com.example.git.VaultMaintenanceEngine
import com.example.sync.DefaultSyncOrchestrator
import com.example.sync.ObsidianWatcherCoordinator
import com.example.sync.SyncOrchestrator
import com.example.sync.SyncScheduler
import com.example.telemetry.CrashReporter
import com.example.telemetry.TelemetryClient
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
    val telemetryClient: TelemetryClient
    val binaryManager: GitBinaryManager
    val gitExecutor: NativeGitExecutor
    val gitEngine: ObsyncGitEngine
    val maintenanceEngine: VaultMaintenanceEngine
    val gitHubRepository: GitHubRepository
    val firebaseGitHubAuthManager: FirebaseGitHubAuthManager
    val syncOrchestrator: SyncOrchestrator
    val obsidianWatcher: ObsidianWatcherCoordinator
}

class DefaultAppContainer(application: Application) : AppContainer {
    override val preferences: ObsyncPreferences = DataStoreObsyncPreferences(application)
    override val tapticSoundEngine: TapticSoundEngine = DefaultTapticSoundEngine(application, preferences)
    override val database: ObsyncDatabase = ObsyncDatabase.getInstance(application)
    override val dao: ObsyncDao = database.obsyncDao()
    override val telemetryClient = TelemetryClient(application, database.telemetryDao())
    override val binaryManager = GitBinaryManager(application)
    override val gitExecutor: NativeGitExecutor = ProcessNativeGitExecutor(binaryManager, telemetryClient)
    override val gitEngine = ObsyncGitEngine(gitExecutor)
    override val maintenanceEngine = VaultMaintenanceEngine(gitExecutor)
    override val gitHubRepository: GitHubRepository = DefaultGitHubRepository(preferences, telemetryClient)
    override val firebaseGitHubAuthManager: FirebaseGitHubAuthManager =
        createFirebaseGitHubAuthManager(application, telemetryClient)
    override val syncOrchestrator: SyncOrchestrator = DefaultSyncOrchestrator(
        context = application,
        dao = dao,
        preferences = preferences,
        gitEngine = gitEngine,
        gitHubRepository = gitHubRepository,
        tapticEngine = tapticSoundEngine,
        telemetryClient = telemetryClient,
    )
    override val obsidianWatcher = ObsidianWatcherCoordinator(
        context = application,
        syncOrchestrator = syncOrchestrator,
    )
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
                val settings = container.preferences.settingsFlow.first()
                container.obsidianWatcher.updateSettings(settings)
                container.obsidianWatcher.updateHasActiveVault(container.dao.getActiveVault() != null)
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

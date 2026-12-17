package com.example

import android.app.Application
import com.example.auth.FirebaseGitHubAuthManager
import com.example.auth.createFirebaseGitHubAuthManager
import com.example.data.github.GitHubRepository
import com.example.data.local.ObsyncDatabase
import com.example.data.prefs.ObsyncPreferences
import com.example.feedback.TapticSoundEngine
import com.example.git.GitBinaryManager
import com.example.git.NativeGitExecutor
import com.example.git.ObsyncGitEngine
import com.example.git.VaultMaintenanceEngine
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

class AppContainer(application: Application) {
    val preferences = ObsyncPreferences(application)
    val tapticSoundEngine = TapticSoundEngine(application, preferences)
    val database = ObsyncDatabase.getInstance(application)
    val dao = database.obsyncDao()
    val telemetryClient = TelemetryClient(application, database.telemetryDao())
    val binaryManager = GitBinaryManager(application)
    val gitExecutor = NativeGitExecutor(binaryManager, telemetryClient)
    val gitEngine = ObsyncGitEngine(gitExecutor)
    val maintenanceEngine = VaultMaintenanceEngine(gitExecutor)
    val gitHubRepository = GitHubRepository(preferences, telemetryClient)
    val firebaseGitHubAuthManager = createFirebaseGitHubAuthManager(application, telemetryClient)
    val syncOrchestrator = SyncOrchestrator(
        context = application,
        dao = dao,
        preferences = preferences,
        gitEngine = gitEngine,
        gitHubRepository = gitHubRepository,
        tapticEngine = tapticSoundEngine,
        telemetryClient = telemetryClient,
    )
    val obsidianWatcher = ObsidianWatcherCoordinator(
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
        container = AppContainer(this)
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

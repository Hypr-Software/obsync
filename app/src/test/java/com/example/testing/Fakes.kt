package com.example.testing

import android.app.Activity
import android.app.Application
import com.example.AppContainer
import com.example.auth.FirebaseGitHubAuthManager
import com.example.auth.GitHubAuthOutcome
import com.example.data.github.AuthorizedReposResult
import com.example.data.github.GitHubRepoDto
import com.example.data.github.GitHubRepository
import com.example.data.github.GitHubUserDto
import com.example.data.github.RemoteCommitCheckResult
import com.example.data.github.RepoValidationResult
import com.example.data.local.ObsyncDao
import com.example.data.local.ObsyncDatabase
import com.example.data.local.SyncLogEntity
import com.example.data.local.TelemetryDao
import com.example.data.local.TelemetryEventEntity
import com.example.data.local.VaultEntity
import com.example.data.prefs.AuthMethod
import com.example.data.prefs.ObsyncPreferences
import com.example.data.prefs.ObsyncSettings
import com.example.feedback.FeedbackCue
import com.example.feedback.TapticSoundEngine
import com.example.git.GitBinaryManager
import com.example.git.GitCommandResult
import com.example.git.GitSyncResult
import com.example.git.NativeGitExecutor
import com.example.git.ObsyncGitEngine
import com.example.git.SyncPhase
import com.example.git.VaultMaintenanceEngine
import com.example.sync.ObsidianWatcherCoordinator
import com.example.sync.SyncOrchestrator
import com.example.telemetry.TelemetryClient
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import java.io.File

class FakeObsyncPreferences(initial: ObsyncSettings = ObsyncSettings()) : ObsyncPreferences {
    val state = MutableStateFlow(initial)
    override val settingsFlow: Flow<ObsyncSettings> = state

    override suspend fun currentSettings(): ObsyncSettings = state.value

    override suspend fun saveGitHubAuth(
        token: String,
        method: AuthMethod,
        firebaseUid: String,
        username: String,
        displayName: String,
        email: String,
        avatarUrl: String,
    ): Boolean {
        state.value = state.value.copy(
            accessToken = token,
            authMethod = method,
            firebaseUid = firebaseUid,
            githubUsername = username,
            githubDisplayName = displayName,
            githubEmail = email,
            githubAvatarUrl = avatarUrl,
            authExpired = false,
        )
        return true
    }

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
            firebaseUid = "",
            githubUsername = "",
            githubDisplayName = "",
            githubEmail = "",
            githubAvatarUrl = "",
            installationManageUrl = "",
            remoteCommitEtag = "",
            lastRemoteCheckTimestamp = 0L,
            authExpired = false,
        )
    }

    override suspend fun setMasterEnabled(enabled: Boolean) {
        state.value = state.value.copy(masterEnabled = enabled)
    }

    override suspend fun setWatcherEnabled(enabled: Boolean) {
        state.value = state.value.copy(watcherEnabled = enabled)
    }

    override suspend fun updateRemoteCheck(etag: String?, timestamp: Long) {
        state.value = state.value.copy(
            remoteCommitEtag = if (!etag.isNullOrBlank()) etag else state.value.remoteCommitEtag,
            lastRemoteCheckTimestamp = timestamp,
        )
    }

    override suspend fun clearRemoteCheck() {
        state.value = state.value.copy(remoteCommitEtag = "", lastRemoteCheckTimestamp = 0L)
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

    override suspend fun getOrCreateTelemetryInstallId(): String = "test-install-id"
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

    override suspend fun completeFirebaseOAuthSignIn(
        token: String,
        firebaseUid: String,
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
        trigger: com.example.data.local.SyncTrigger,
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

class FakeFirebaseGitHubAuthManager : FirebaseGitHubAuthManager {
    var signedIn = false
    var signedInWithGitHub = 0
    var signOutCount = 0

    override fun isFirebaseSignedIn(): Boolean = signedIn

    override fun isGitHubProviderLinked(): Boolean = signedIn

    override fun currentFirebaseUid(): String = if (signedIn) "firebase-uid" else ""

    override suspend fun consumePendingAuthResult(): GitHubAuthOutcome? = null

    override suspend fun signInWithGitHub(activity: Activity): GitHubAuthOutcome {
        signedInWithGitHub++
        return GitHubAuthOutcome.Cancelled("cancelled in test")
    }

    override suspend fun linkGitHubToCurrentUser(activity: Activity): GitHubAuthOutcome = GitHubAuthOutcome.Cancelled("cancelled in test")

    override suspend fun signInWithGoogleAndLinkGitHub(activity: Activity): GitHubAuthOutcome = GitHubAuthOutcome.Cancelled("cancelled in test")

    override suspend fun reauthenticateGitHub(activity: Activity): GitHubAuthOutcome = GitHubAuthOutcome.Cancelled("cancelled in test")

    override suspend fun signOut() {
        signedIn = false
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

class FakeAppContainer(application: Application) : AppContainer {
    val fakePreferences = FakeObsyncPreferences()
    val fakeDao = FakeObsyncDao()
    val fakeTapticSoundEngine = FakeTapticSoundEngine()
    val fakeGitHubRepository = FakeGitHubRepository()
    val fakeSyncOrchestrator = FakeSyncOrchestrator()
    val fakeFirebaseGitHubAuthManager = FakeFirebaseGitHubAuthManager()
    val fakeGitExecutor = FakeNativeGitExecutor()

    override val preferences: ObsyncPreferences = fakePreferences
    override val tapticSoundEngine: TapticSoundEngine = fakeTapticSoundEngine
    override val database: ObsyncDatabase
        get() = error("Database is not available in unit tests")
    override val dao: ObsyncDao = fakeDao
    override val telemetryClient = TelemetryClient(application, FakeTelemetryDao())
    override val binaryManager = GitBinaryManager(application)
    override val gitExecutor: NativeGitExecutor = fakeGitExecutor
    override val gitEngine = ObsyncGitEngine(fakeGitExecutor)
    override val maintenanceEngine = VaultMaintenanceEngine(fakeGitExecutor)
    override val gitHubRepository: GitHubRepository = fakeGitHubRepository
    override val firebaseGitHubAuthManager: FirebaseGitHubAuthManager = fakeFirebaseGitHubAuthManager
    override val syncOrchestrator: SyncOrchestrator = fakeSyncOrchestrator
    override val obsidianWatcher = ObsidianWatcherCoordinator(application, fakeSyncOrchestrator)
}

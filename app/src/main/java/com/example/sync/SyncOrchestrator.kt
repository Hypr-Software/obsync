package com.example.sync

import android.content.Context
import android.os.Build
import com.example.data.github.GitHubRepository
import com.example.data.github.RemoteCommitCheckResult
import com.example.data.local.ObsyncDao
import com.example.data.local.SyncLogEntity
import com.example.data.local.SyncOutcome
import com.example.data.local.SyncTrigger
import com.example.data.local.VaultEntity
import com.example.data.local.VaultSyncStatus
import com.example.data.prefs.ObsyncPreferences
import com.example.feedback.FeedbackCue
import com.example.feedback.TapticSoundEngine
import com.example.git.GitSyncResult
import com.example.git.ObsyncGitEngine
import com.example.git.SyncPhase
import com.example.telemetry.TelemetryClient
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.io.File

interface SyncOrchestrator {
    val activeSyncPhase: StateFlow<SyncPhase?>
    val isAuthExpired: StateFlow<Boolean>

    fun setExternalPhase(phase: SyncPhase?)

    fun clearAuthExpired()

    fun markAuthExpired()

    suspend fun performSync(
        trigger: SyncTrigger,
        showPillToast: Boolean,
    ): GitSyncResult

    suspend fun checkRemoteUpdatesAndPullIfNeeded(
        showPillToast: Boolean,
        pullIfChanged: Boolean = true,
    ): Boolean

    suspend fun refreshPendingCount()

    companion object {
        fun isGitAuthFailureOutput(text: String): Boolean {
            if (text.isBlank()) return false
            return text.contains("Authentication failed", ignoreCase = true) ||
                text.contains("401", ignoreCase = true) ||
                text.contains("could not read Username", ignoreCase = true) ||
                text.contains("could not read Password", ignoreCase = true) ||
                text.contains("Invalid username or", ignoreCase = true) ||
                text.contains("Bad credentials", ignoreCase = true) ||
                text.contains("returned error: 403", ignoreCase = true) ||
                text.contains("Write access to repository not granted", ignoreCase = true)
        }
    }
}

internal fun SyncTrigger.initialSyncingMessage(): String = when (this) {
    SyncTrigger.OBSIDIAN_EXIT, SyncTrigger.MANUAL_PUSH -> "Saving changes..."
    else -> "Checking for updates"
}

class DefaultSyncOrchestrator(
    private val context: Context,
    private val dao: ObsyncDao,
    private val preferences: ObsyncPreferences,
    private val gitEngine: ObsyncGitEngine,
    private val gitHubRepository: GitHubRepository,
    private val tapticEngine: TapticSoundEngine? = null,
    private val telemetryClient: TelemetryClient? = null,
) : SyncOrchestrator {
    private val syncMutex = Mutex()
    private val orchestratorScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val _activeSyncPhase = MutableStateFlow<SyncPhase?>(null)
    override val activeSyncPhase: StateFlow<SyncPhase?> = _activeSyncPhase.asStateFlow()

    private val _isAuthExpired = MutableStateFlow(false)
    override val isAuthExpired: StateFlow<Boolean> = _isAuthExpired.asStateFlow()

    init {
        orchestratorScope.launch {
            runCatching {
                _isAuthExpired.value = preferences.settingsFlow.first().authExpired
            }
        }
    }

    override fun setExternalPhase(phase: SyncPhase?) {
        _activeSyncPhase.value = phase
    }

    override fun clearAuthExpired() {
        _isAuthExpired.value = false
        orchestratorScope.launch {
            runCatching { preferences.setAuthExpired(false) }
        }
    }

    override fun markAuthExpired() {
        _isAuthExpired.value = true
        orchestratorScope.launch {
            runCatching { preferences.setAuthExpired(true) }
        }
    }

    override suspend fun performSync(
        trigger: SyncTrigger,
        showPillToast: Boolean,
    ): GitSyncResult = syncMutex.withLock {
        val settings = preferences.currentSettings()
        if (!settings.masterEnabled) {
            if (showPillToast) PillToastBus.dismissIfSyncing()
            return@withLock GitSyncResult(
                outcome = SyncOutcome.FAILED,
                summary = "Obsync master toggle is OFF.",
                toastMessage = "Obsync · Paused",
            )
        }

        val vault = dao.getActiveVault()
            ?: run {
                if (showPillToast) PillToastBus.dismissIfSyncing()
                return@withLock GitSyncResult(
                    outcome = SyncOutcome.FAILED,
                    summary = "No cloned repository configured.",
                    toastMessage = "Obsync · No vault cloned",
                )
            }

        if (!settings.isSignedIn) {
            val failed = GitSyncResult(
                outcome = SyncOutcome.FAILED,
                summary = "GitHub account not signed in.",
                toastMessage = "Obsync · Sign in required",
            )
            recordFailure(vault, trigger, failed)
            if (showPillToast) {
                PillToastBus.emit(context, failed.toastMessage, PillToastTone.ERROR)
            }
            return@withLock failed
        }

        if (!File(vault.localPath, ".git").exists()) {
            val failed = GitSyncResult(
                outcome = SyncOutcome.FAILED,
                summary = "Local clone missing at ${vault.localPath}",
                toastMessage = "Sync failed · Clone missing",
            )
            recordFailure(vault, trigger, failed)
            if (showPillToast) {
                PillToastBus.emit(context, failed.toastMessage, PillToastTone.ERROR)
            }
            return@withLock failed
        }

        if (!NetworkMonitor.isOnline(context)) {
            val offlineResult = GitSyncResult(
                outcome = SyncOutcome.FAILED,
                summary = NetworkMonitor.OFFLINE_TOAST_MESSAGE,
                toastMessage = NetworkMonitor.OFFLINE_TOAST_MESSAGE,
            )
            dao.upsertVault(
                vault.copy(
                    lastSyncStatus = if (vault.statusEnum == VaultSyncStatus.SYNCING) {
                        VaultSyncStatus.IDLE.name
                    } else {
                        vault.lastSyncStatus
                    },
                    lastSyncMessage = "Offline · Waiting for connection",
                ),
            )
            if (showPillToast) {
                PillToastBus.emit(
                    context = context,
                    message = "",
                    tone = PillToastTone.OFFLINE,
                )
            }
            return@withLock offlineResult
        }

        val initialToastMessage = trigger.initialSyncingMessage()
        if (showPillToast) {
            PillToastBus.emit(
                context = context,
                message = initialToastMessage,
                tone = PillToastTone.SYNCING,
            )
        }

        dao.upsertVault(
            vault.copy(
                lastSyncStatus = VaultSyncStatus.SYNCING.name,
                lastSyncMessage = when (trigger) {
                    SyncTrigger.OBSIDIAN_OPEN, SyncTrigger.MANUAL_PULL, SyncTrigger.REMOTE_UPDATE ->
                        "Checking for updates..."

                    SyncTrigger.OBSIDIAN_EXIT, SyncTrigger.MANUAL_PUSH -> "Saving changes..."

                    else -> "Checking for updates..."
                },
                lastErrorMessage = "",
            ),
        )

        val deviceLabel = Build.MODEL?.takeIf { it.isNotBlank() } ?: "Android"
        val authorName = settings.authorName
        val authorEmail = settings.authorEmail
        var lastPhase = SyncPhase.CHECKING
        val syncStartMs = System.currentTimeMillis()
        val networkType = NetworkMonitor.networkTypeLabel(context)

        val onPhaseUpdate: (SyncPhase) -> Unit = { phase ->
            val previousPhase = _activeSyncPhase.value
            lastPhase = phase
            _activeSyncPhase.value = phase
            if (phase != previousPhase) {
                if (PillToastBus.isAppInForeground.value) {
                    when (phase) {
                        SyncPhase.CHECKING -> Unit
                        SyncPhase.PULL -> tapticEngine?.play(FeedbackCue.DOWNLINK)
                        SyncPhase.PUSH -> tapticEngine?.play(FeedbackCue.UPLINK)
                    }
                }
                if (showPillToast) {
                    when (phase) {
                        SyncPhase.CHECKING -> Unit

                        SyncPhase.PULL -> PillToastBus.emit(
                            context = context,
                            message = if (trigger == SyncTrigger.OBSIDIAN_EXIT) "Saving changes..." else "Downloading changes",
                            tone = PillToastTone.SYNCING,
                        )

                        SyncPhase.PUSH -> PillToastBus.emit(
                            context = context,
                            message = if (trigger == SyncTrigger.OBSIDIAN_EXIT) "Saving changes..." else "Pushing changes...",
                            tone = PillToastTone.SYNCING,
                        )
                    }
                }
            }
        }

        val result = try {
            when (trigger) {
                SyncTrigger.OBSIDIAN_OPEN, SyncTrigger.MANUAL_PULL, SyncTrigger.REMOTE_UPDATE -> {
                    _activeSyncPhase.value = SyncPhase.CHECKING
                    gitEngine.pullForObsidianOpen(
                        vault = vault,
                        token = settings.accessToken,
                        authorName = authorName,
                        authorEmail = authorEmail,
                        customBinaryPath = settings.customGitBinaryPath,
                        onPhaseChange = onPhaseUpdate,
                    )
                }

                SyncTrigger.OBSIDIAN_EXIT, SyncTrigger.MANUAL_PUSH -> {
                    _activeSyncPhase.value = SyncPhase.CHECKING
                    gitEngine.commitAndPushForObsidianExit(
                        vault = vault,
                        token = settings.accessToken,
                        authorName = authorName,
                        authorEmail = authorEmail,
                        commitTemplate = settings.commitMessageTemplate,
                        deviceLabel = deviceLabel,
                        customBinaryPath = settings.customGitBinaryPath,
                        onPhaseChange = onPhaseUpdate,
                    )
                }

                SyncTrigger.PERIODIC, SyncTrigger.MANUAL_SYNC, SyncTrigger.CLONE -> {
                    _activeSyncPhase.value = SyncPhase.CHECKING
                    gitEngine.syncNow(
                        vault = vault,
                        token = settings.accessToken,
                        authorName = authorName,
                        authorEmail = authorEmail,
                        commitTemplate = settings.commitMessageTemplate,
                        deviceLabel = deviceLabel,
                        customBinaryPath = settings.customGitBinaryPath,
                        onPhaseChange = onPhaseUpdate,
                    )
                }
            }
        } catch (ce: CancellationException) {
            if (showPillToast) PillToastBus.dismissIfSyncing()
            throw ce
        } catch (err: Throwable) {
            telemetryClient?.recordError(
                eventType = "sync_exception",
                message = err.localizedMessage ?: "Unexpected exception during sync",
                throwable = err,
                context = mapOf(
                    "trigger" to trigger.name,
                    "last_phase" to lastPhase.name,
                    "network_type" to networkType,
                ),
                explicitSecrets = listOfNotNull(settings.accessToken.takeIf { it.isNotBlank() }),
            )
            GitSyncResult(
                outcome = SyncOutcome.FAILED,
                summary = err.localizedMessage ?: "Unexpected sync error",
                toastMessage = "Sync failed",
                rawOutput = err.stackTraceToString(),
                durationMs = System.currentTimeMillis() - syncStartMs,
            )
        } finally {
            _activeSyncPhase.value = null
        }

        if (SyncOrchestrator.isGitAuthFailureOutput(result.rawOutput) || SyncOrchestrator.isGitAuthFailureOutput(result.summary)) {
            markAuthExpired()
        } else if (result.outcome != SyncOutcome.FAILED) {
            clearAuthExpired()
        }

        val nextStatus = when (result.outcome) {
            SyncOutcome.ALREADY_UP_TO_DATE -> VaultSyncStatus.UP_TO_DATE
            SyncOutcome.PULLED, SyncOutcome.PUSHED, SyncOutcome.CLONED -> VaultSyncStatus.SYNCED
            SyncOutcome.CONFLICT_RESOLVED -> VaultSyncStatus.CONFLICT_RESOLVED
            SyncOutcome.FAILED -> VaultSyncStatus.ERROR
        }

        val now = System.currentTimeMillis()
        dao.upsertVault(
            vault.copy(
                lastSyncStatus = nextStatus.name,
                lastSyncMessage = result.summary,
                lastSyncTimestamp = now,
                lastCommitSha = result.commitSha.ifBlank { vault.lastCommitSha },
                lastCommitTimestamp = result.commitTimestampMs.takeIf { it > 0L } ?: vault.lastCommitTimestamp,
                pendingChangesCount = result.pendingChangesCount,
                lastErrorMessage = if (result.outcome == SyncOutcome.FAILED) result.summary else "",
            ),
        )
        preferences.updateRemoteCheck(etag = null, timestamp = now)

        recordSyncLog(
            SyncLogEntity(
                vaultName = vault.repoFullName,
                trigger = trigger.name,
                outcome = result.outcome.name,
                summary = result.summary,
                conflictFilesCsv = result.conflictFiles.joinToString("|"),
                rawOutput = result.rawOutput,
                durationMs = result.durationMs,
            ),
        )

        if (result.outcome == SyncOutcome.FAILED) {
            telemetryClient?.recordError(
                eventType = "sync_failed",
                message = result.summary,
                context = mapOf(
                    "trigger" to trigger.name,
                    "outcome" to result.outcome.name,
                    "duration_ms" to result.durationMs,
                    "last_phase" to lastPhase.name,
                    "network_type" to networkType,
                    "raw_output_tail" to result.rawOutput.takeLast(600),
                ),
                explicitSecrets = listOfNotNull(settings.accessToken.takeIf { it.isNotBlank() }),
            )
        } else {
            telemetryClient?.recordEvent(
                eventType = "sync_completed",
                level = if (result.outcome == SyncOutcome.CONFLICT_RESOLVED) "warn" else "info",
                message = result.summary,
                context = mapOf(
                    "trigger" to trigger.name,
                    "outcome" to result.outcome.name,
                    "duration_ms" to result.durationMs,
                    "last_phase" to lastPhase.name,
                    "network_type" to networkType,
                    "pending_changes_count" to result.pendingChangesCount,
                    "conflict_count" to result.conflictFiles.size,
                ),
            )
        }

        if (showPillToast) {
            val tone = when (result.outcome) {
                SyncOutcome.ALREADY_UP_TO_DATE,
                SyncOutcome.PULLED,
                SyncOutcome.PUSHED,
                SyncOutcome.CLONED,
                -> PillToastTone.SUCCESS

                SyncOutcome.CONFLICT_RESOLVED -> PillToastTone.WARNING

                SyncOutcome.FAILED -> PillToastTone.ERROR
            }
            val displayToastMessage = when {
                result.outcome == SyncOutcome.ALREADY_UP_TO_DATE -> "Already up to date"
                result.outcome == SyncOutcome.PUSHED && trigger == SyncTrigger.OBSIDIAN_EXIT -> "Changes saved"
                else -> result.toastMessage
            }
            val emitted = PillToastBus.emit(context, displayToastMessage, tone)
            if (emitted && tone == PillToastTone.SUCCESS) {
                // App is not open: play callout sound without haptics
                tapticEngine?.play(FeedbackCue.CALLOUT, allowHaptics = false)
            }
        } else if (PillToastBus.isAppInForeground.value) {
            when (result.outcome) {
                SyncOutcome.PULLED,
                SyncOutcome.PUSHED,
                SyncOutcome.CLONED,
                SyncOutcome.ALREADY_UP_TO_DATE,
                -> if (result.conflictFiles.isNotEmpty()) {
                    tapticEngine?.play(FeedbackCue.SHAKE)
                } else {
                    tapticEngine?.play(FeedbackCue.SEAL)
                }

                SyncOutcome.CONFLICT_RESOLVED -> tapticEngine?.play(FeedbackCue.SHAKE)

                SyncOutcome.FAILED -> tapticEngine?.play(FeedbackCue.NUDGE)
            }
        }

        return@withLock result
    }

    override suspend fun checkRemoteUpdatesAndPullIfNeeded(
        showPillToast: Boolean,
        pullIfChanged: Boolean,
    ): Boolean {
        if (syncMutex.isLocked) return false
        if (!NetworkMonitor.isOnline(context)) return false
        val settings = preferences.currentSettings()
        if (!settings.masterEnabled || !settings.isSignedIn) return false

        val vault = dao.getActiveVault() ?: return false
        if (!File(vault.localPath, ".git").exists()) return false

        val now = System.currentTimeMillis()
        return when (
            val check = gitHubRepository.checkRemoteHeadCommit(
                token = settings.accessToken,
                owner = vault.repoOwner,
                repo = vault.repoName,
                branch = vault.defaultBranch,
                cachedEtag = settings.remoteCommitEtag,
            )
        ) {
            is RemoteCommitCheckResult.NotModified -> {
                preferences.updateRemoteCheck(etag = null, timestamp = now)
                clearAuthExpired()
                false
            }

            is RemoteCommitCheckResult.Unauthorized -> {
                markAuthExpired()
                preferences.updateRemoteCheck(etag = null, timestamp = now)
                telemetryClient?.recordError(
                    eventType = "sync_auth_expired",
                    message = "Remote commit check returned 401 Unauthorized",
                    level = "warn",
                )
                false
            }

            is RemoteCommitCheckResult.NewCommit -> {
                clearAuthExpired()
                preferences.updateRemoteCheck(etag = check.etag, timestamp = now)
                val localMatches = vault.lastCommitSha.isNotBlank() &&
                    check.sha.startsWith(vault.lastCommitSha, ignoreCase = true)
                if (!localMatches) {
                    if (pullIfChanged) {
                        performSync(trigger = SyncTrigger.REMOTE_UPDATE, showPillToast = showPillToast)
                        true
                    } else {
                        val authorName = settings.authorName
                        val authorEmail = settings.authorEmail
                        gitEngine.fetchRemoteTrackingRef(
                            vault = vault,
                            token = settings.accessToken,
                            authorName = authorName,
                            authorEmail = authorEmail,
                            customBinaryPath = settings.customGitBinaryPath,
                        )
                        false
                    }
                } else {
                    false
                }
            }

            is RemoteCommitCheckResult.Error -> {
                preferences.updateRemoteCheck(etag = null, timestamp = now)
                telemetryClient?.recordError(
                    eventType = "remote_check_error",
                    message = check.message,
                    level = "warn",
                )
                false
            }
        }
    }

    override suspend fun refreshPendingCount() {
        if (syncMutex.isLocked) return
        val vault = dao.getActiveVault() ?: return
        val settings = preferences.currentSettings()
        val repoDir = File(vault.localPath)
        val count = gitEngine.countPendingChanges(repoDir, settings.customGitBinaryPath)
        val (sha, commitTs) = if (vault.lastCommitTimestamp == 0L || vault.lastCommitSha.isBlank()) {
            gitEngine.readHeadInfo(repoDir, settings.customGitBinaryPath)
        } else {
            vault.lastCommitSha to vault.lastCommitTimestamp
        }
        if (count != vault.pendingChangesCount ||
            (sha.isNotBlank() && sha != vault.lastCommitSha) ||
            (commitTs > 0L && commitTs != vault.lastCommitTimestamp)
        ) {
            dao.upsertVault(
                vault.copy(
                    pendingChangesCount = count,
                    lastCommitSha = sha.ifBlank { vault.lastCommitSha },
                    lastCommitTimestamp = commitTs.takeIf { it > 0L } ?: vault.lastCommitTimestamp,
                ),
            )
        }
    }

    private suspend fun recordFailure(
        vault: VaultEntity,
        trigger: SyncTrigger,
        result: GitSyncResult,
    ) {
        dao.upsertVault(
            vault.copy(
                lastSyncStatus = VaultSyncStatus.ERROR.name,
                lastSyncMessage = result.summary,
                lastSyncTimestamp = System.currentTimeMillis(),
                lastErrorMessage = result.summary,
            ),
        )
        recordSyncLog(
            SyncLogEntity(
                vaultName = vault.repoFullName,
                trigger = trigger.name,
                outcome = SyncOutcome.FAILED.name,
                summary = result.summary,
                rawOutput = result.rawOutput,
            ),
        )
        telemetryClient?.recordError(
            eventType = "sync_failed",
            message = result.summary,
            context = mapOf(
                "trigger" to trigger.name,
                "outcome" to SyncOutcome.FAILED.name,
                "network_type" to NetworkMonitor.networkTypeLabel(context),
            ),
        )
    }

    private suspend fun recordSyncLog(log: SyncLogEntity) {
        dao.insertSyncLog(log)
        dao.pruneSyncLogs(MAX_SYNC_LOGS)
    }

    private companion object {
        const val MAX_SYNC_LOGS = 500
    }
}

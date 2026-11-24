package com.hypr.obsync.sync

import android.content.Context
import android.os.Build
import com.hypr.obsync.R
import com.hypr.obsync.auth.TokenProvider
import com.hypr.obsync.data.github.GitHubRepository
import com.hypr.obsync.data.github.RemoteCommitCheckResult
import com.hypr.obsync.data.local.ObsyncDao
import com.hypr.obsync.data.local.SyncLogEntity
import com.hypr.obsync.data.local.SyncOutcome
import com.hypr.obsync.data.local.SyncTrigger
import com.hypr.obsync.data.local.VaultEntity
import com.hypr.obsync.data.local.VaultSyncStatus
import com.hypr.obsync.data.prefs.ObsyncPreferences
import com.hypr.obsync.feedback.FeedbackCue
import com.hypr.obsync.feedback.TapticSoundEngine
import com.hypr.obsync.git.GitSyncResult
import com.hypr.obsync.git.ObsyncGitEngine
import com.hypr.obsync.git.SyncPhase
import com.hypr.obsync.sync.timing.AdaptiveTimingStore
import com.hypr.obsync.sync.timing.EnvironmentPosture
import com.hypr.obsync.sync.timing.EnvironmentPostureProvider
import com.hypr.obsync.sync.timing.OpenPullPlan
import com.hypr.obsync.sync.timing.SyncDecisionContext
import com.hypr.obsync.sync.timing.SyncDecisionEngine
import com.hypr.obsync.sync.timing.UnlockPrefetchPlan
import com.hypr.obsync.sync.timing.VaultDirtyState
import com.hypr.obsync.sync.timing.VaultDirtyTracker
import com.hypr.obsync.telemetry.TelemetryClient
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

    suspend fun performSmartOpenSync(
        showPillToast: Boolean,
    ): GitSyncResult = performSync(SyncTrigger.OBSIDIAN_OPEN, showPillToast)

    suspend fun performUnlockPrefetch(): Boolean = false

    suspend fun performOptimisticExitPush(
        showPillToast: Boolean,
        checkStatusIfUncertain: Boolean = false,
        capturedDirtyGeneration: Long? = null,
    ): GitSyncResult = performSync(SyncTrigger.OBSIDIAN_EXIT, showPillToast)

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

internal fun SyncTrigger.initialSyncingMessage(context: Context): String = when (this) {
    SyncTrigger.OBSIDIAN_EXIT, SyncTrigger.MANUAL_PUSH -> context.getString(R.string.sync_pill_saving_changes)
    else -> context.getString(R.string.sync_pill_checking_updates)
}

class DefaultSyncOrchestrator(
    private val context: Context,
    private val dao: ObsyncDao,
    private val preferences: ObsyncPreferences,
    private val gitEngine: ObsyncGitEngine,
    private val gitHubRepository: GitHubRepository,
    private val tokenProvider: TokenProvider,
    private val tapticEngine: TapticSoundEngine? = null,
    private val telemetryClient: TelemetryClient? = null,
    private val dirtyTracker: VaultDirtyTracker? = null,
    private val postureProvider: EnvironmentPostureProvider? = null,
    private val timingStore: AdaptiveTimingStore? = null,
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
            PillToastBus.resolveSyncing(context.getString(R.string.sync_pill_paused), PillToastTone.ERROR)
            return@withLock GitSyncResult(
                outcome = SyncOutcome.FAILED,
                summary = context.getString(R.string.sync_summary_master_off),
                toastMessage = context.getString(R.string.sync_pill_paused),
            )
        }

        val vault = dao.getActiveVault()
            ?: run {
                PillToastBus.resolveSyncing(context.getString(R.string.sync_pill_no_vault), PillToastTone.ERROR)
                return@withLock GitSyncResult(
                    outcome = SyncOutcome.FAILED,
                    summary = context.getString(R.string.sync_summary_no_vault),
                    toastMessage = context.getString(R.string.sync_pill_no_vault),
                )
            }

        if (!settings.isSignedIn) {
            val failed = GitSyncResult(
                outcome = SyncOutcome.FAILED,
                summary = context.getString(R.string.sync_summary_not_signed_in),
                toastMessage = context.getString(R.string.sync_pill_sign_in_required),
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
                summary = context.getString(R.string.sync_summary_clone_missing, vault.localPath),
                toastMessage = context.getString(R.string.sync_pill_clone_missing),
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
                summary = context.getString(R.string.offline_toast_message),
                toastMessage = context.getString(R.string.offline_toast_message),
            )
            dao.upsertVault(
                vault.copy(
                    lastSyncStatus = if (vault.statusEnum == VaultSyncStatus.SYNCING) {
                        VaultSyncStatus.IDLE.name
                    } else {
                        vault.lastSyncStatus
                    },
                    lastSyncMessage = context.getString(R.string.sync_lastmsg_offline),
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

        val initialToastMessage = trigger.initialSyncingMessage(context)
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
                        context.getString(R.string.sync_lastmsg_checking)

                    SyncTrigger.OBSIDIAN_EXIT, SyncTrigger.MANUAL_PUSH -> context.getString(R.string.sync_pill_saving_changes)

                    else -> context.getString(R.string.sync_lastmsg_checking)
                },
                lastErrorMessage = "",
            ),
        )

        val deviceLabel = Build.MODEL?.takeIf { it.isNotBlank() } ?: "Android"
        val authorName = settings.authorName
        val authorEmail = settings.authorEmail
        val token = tokenProvider.freshAccessToken()
        if (token == null) {
            markAuthExpired()
            val failed = GitSyncResult(
                outcome = SyncOutcome.FAILED,
                summary = context.getString(R.string.sync_summary_session_expired),
                toastMessage = context.getString(R.string.sync_pill_session_expired),
            )
            recordFailure(vault, trigger, failed)
            if (showPillToast) {
                PillToastBus.emit(context, failed.toastMessage, PillToastTone.ERROR)
            }
            return@withLock failed
        }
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
                            message = if (trigger == SyncTrigger.OBSIDIAN_EXIT) {
                                context.getString(R.string.sync_pill_saving_changes)
                            } else {
                                context.getString(R.string.sync_pill_downloading)
                            },
                            tone = PillToastTone.SYNCING,
                        )

                        SyncPhase.PUSH -> PillToastBus.emit(
                            context = context,
                            message = if (trigger == SyncTrigger.OBSIDIAN_EXIT) {
                                context.getString(R.string.sync_pill_saving_changes)
                            } else {
                                context.getString(R.string.sync_pill_pushing)
                            },
                            tone = PillToastTone.SYNCING,
                        )
                    }
                }
            }
        }

        suspend fun runGitOperation(activeToken: String): GitSyncResult = when (trigger) {
            SyncTrigger.OBSIDIAN_OPEN, SyncTrigger.MANUAL_PULL, SyncTrigger.REMOTE_UPDATE -> {
                _activeSyncPhase.value = SyncPhase.CHECKING
                gitEngine.pullForObsidianOpen(
                    vault = vault,
                    token = activeToken,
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
                    token = activeToken,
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
                    token = activeToken,
                    authorName = authorName,
                    authorEmail = authorEmail,
                    commitTemplate = settings.commitMessageTemplate,
                    deviceLabel = deviceLabel,
                    customBinaryPath = settings.customGitBinaryPath,
                    onPhaseChange = onPhaseUpdate,
                )
            }
        }

        val result = try {
            val firstResult = runGitOperation(token)
            if (isRetryableAuthFailure(firstResult)) {
                val refreshed = tokenProvider.refreshAfterUnauthorized(token)
                if (refreshed != null && refreshed != token) {
                    runGitOperation(refreshed)
                } else {
                    firstResult
                }
            } else {
                firstResult
            }
        } catch (ce: CancellationException) {
            PillToastBus.resolveSyncing(context.getString(R.string.sync_pill_cancelled), PillToastTone.ERROR)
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
                explicitSecrets = listOfNotNull(token.takeIf { it.isNotBlank() }),
            )
            GitSyncResult(
                outcome = SyncOutcome.FAILED,
                summary = err.localizedMessage ?: context.getString(R.string.sync_summary_unexpected),
                toastMessage = context.getString(R.string.sync_pill_failed),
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
        val updatedCommitSha = result.commitSha.ifBlank { vault.lastCommitSha }
        val clearEtagBecauseShaChanged = result.commitSha.isNotBlank() &&
            !result.commitSha.equals(vault.lastCommitSha, ignoreCase = true)
        dao.upsertVault(
            vault.copy(
                lastSyncStatus = nextStatus.name,
                lastSyncMessage = result.summary,
                lastSyncTimestamp = now,
                lastCommitSha = updatedCommitSha,
                lastCommitTimestamp = result.commitTimestampMs.takeIf { it > 0L } ?: vault.lastCommitTimestamp,
                pendingChangesCount = result.pendingChangesCount,
                lastErrorMessage = if (result.outcome == SyncOutcome.FAILED) result.summary else "",
                hasUnpushedCommits = if (result.outcome == SyncOutcome.PUSHED || result.outcome == SyncOutcome.CLONED) {
                    false
                } else {
                    result.hasUnpushedCommits
                },
            ),
        )
        if (clearEtagBecauseShaChanged &&
            (result.outcome == SyncOutcome.PUSHED || result.outcome == SyncOutcome.PULLED || result.outcome == SyncOutcome.CONFLICT_RESOLVED)
        ) {
            preferences.updateRemoteCheck(etag = null, timestamp = now, boundCommitSha = "")
            preferences.updatePrefetchState(sha = "", timestamp = 0L)
        } else {
            preferences.updateRemoteCheck(etag = null, timestamp = now)
        }
        if (trigger == SyncTrigger.OBSIDIAN_OPEN && result.outcome != SyncOutcome.FAILED) {
            timingStore?.recordOpenSyncLatency(result.durationMs)
        }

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
                explicitSecrets = listOfNotNull(token.takeIf { it.isNotBlank() }),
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
            if (trigger == SyncTrigger.OBSIDIAN_EXIT && result.outcome == SyncOutcome.ALREADY_UP_TO_DATE) {
                PillToastBus.dismissSyncing()
            } else {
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
                    result.outcome == SyncOutcome.ALREADY_UP_TO_DATE -> context.getString(R.string.sync_pill_already_up_to_date)
                    result.outcome == SyncOutcome.PUSHED && trigger == SyncTrigger.OBSIDIAN_EXIT -> context.getString(R.string.sync_pill_changes_saved)
                    else -> result.toastMessage
                }
                val emitted = PillToastBus.emit(context, displayToastMessage, tone)
                if (emitted && tone == PillToastTone.SUCCESS) {
                    // App is not open: play callout sound without haptics
                    tapticEngine?.play(FeedbackCue.CALLOUT, allowHaptics = false)
                }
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

    override suspend fun performSmartOpenSync(
        showPillToast: Boolean,
    ): GitSyncResult {
        val openStartMs = System.currentTimeMillis()
        val settings = preferences.currentSettings()
        if (!settings.masterEnabled || !settings.isSignedIn) {
            return performSync(SyncTrigger.OBSIDIAN_OPEN, showPillToast)
        }
        val vault = dao.getActiveVault() ?: return performSync(SyncTrigger.OBSIDIAN_OPEN, showPillToast)
        if (!File(vault.localPath, ".git").exists()) return performSync(SyncTrigger.OBSIDIAN_OPEN, showPillToast)

        val posture = postureProvider?.currentPosture() ?: EnvironmentPosture()
        val trackerSnap = dirtyTracker?.snapshot?.value
        val modelSnap = timingStore?.currentSnapshot() ?: com.hypr.obsync.sync.timing.TimingModelSnapshot()
        val decisionCtx = SyncDecisionContext(
            dirtyState = trackerSnap?.dirtyState ?: VaultDirtyState.UNCERTAIN,
            hasUnpushedCommits = vault.hasUnpushedCommits,
            posture = posture,
            modelSnapshot = modelSnap,
            preset = posture.effectiveTimingPreset,
            nowMs = openStartMs,
            lastRemoteCheckMs = settings.lastRemoteCheckTimestamp,
            lastWriteMs = trackerSnap?.lastWriteTimestampMs ?: 0L,
            lastCommitSha = vault.lastCommitSha,
            remoteCommitEtag = settings.remoteCommitEtag,
            etagBoundCommitSha = settings.etagBoundCommitSha,
            lastPrefetchSha = settings.lastPrefetchSha,
            lastPrefetchMs = settings.lastPrefetchTimestamp,
            isSessionIdle = false,
        )

        return when (val plan = SyncDecisionEngine.decideObsidianOpen(decisionCtx)) {
            is OpenPullPlan.SkipNetworkCheck -> {
                timingStore?.recordTransition(
                    eventType = "OBSIDIAN_OPEN",
                    dirtyState = decisionCtx.dirtyState.name,
                    posture = posture.policyLabel.name,
                    actionTaken = "SKIP_FRESH_TTL",
                )
                if (showPillToast) {
                    PillToastBus.resolveSyncing(context.getString(R.string.sync_pill_already_up_to_date), PillToastTone.SUCCESS)
                }
                GitSyncResult(
                    outcome = SyncOutcome.ALREADY_UP_TO_DATE,
                    summary = context.getString(R.string.git_summary_already_origin, vault.defaultBranch),
                    toastMessage = context.getString(R.string.sync_pill_already_up_to_date),
                    commitSha = vault.lastCommitSha,
                    durationMs = System.currentTimeMillis() - openStartMs,
                )
            }

            is OpenPullPlan.LocalMergeOnly -> syncMutex.withLock {
                if (showPillToast) {
                    PillToastBus.emit(context, context.getString(R.string.sync_pill_downloading), PillToastTone.SYNCING)
                }
                val token = tokenProvider.freshAccessToken()
                if (token == null) {
                    markAuthExpired()
                    return@withLock GitSyncResult(
                        outcome = SyncOutcome.FAILED,
                        summary = context.getString(R.string.sync_summary_session_expired),
                        toastMessage = context.getString(R.string.sync_pill_session_expired),
                    )
                }
                val res = gitEngine.mergePrefetchedRemote(
                    vault = vault,
                    token = token,
                    authorName = settings.authorName,
                    authorEmail = settings.authorEmail,
                    customBinaryPath = settings.customGitBinaryPath,
                )
                val finishMs = System.currentTimeMillis()
                preferences.updatePrefetchState(sha = "", timestamp = 0L)
                preferences.updateRemoteCheck(etag = null, timestamp = finishMs, boundCommitSha = "")
                if (res.outcome != SyncOutcome.FAILED) {
                    dao.upsertVault(
                        vault.copy(
                            lastSyncStatus = if (res.outcome == SyncOutcome.CONFLICT_RESOLVED) {
                                VaultSyncStatus.CONFLICT_RESOLVED.name
                            } else {
                                VaultSyncStatus.SYNCED.name
                            },
                            lastSyncMessage = res.summary,
                            lastSyncTimestamp = finishMs,
                            lastCommitSha = res.commitSha.ifBlank { vault.lastCommitSha },
                            lastCommitTimestamp = res.commitTimestampMs.takeIf { it > 0L } ?: vault.lastCommitTimestamp,
                            pendingChangesCount = res.pendingChangesCount,
                            lastErrorMessage = "",
                        ),
                    )
                    timingStore?.recordOpenSyncLatency(finishMs - openStartMs)
                }
                timingStore?.recordTransition(
                    eventType = "OBSIDIAN_OPEN",
                    dirtyState = decisionCtx.dirtyState.name,
                    posture = posture.policyLabel.name,
                    actionTaken = "LOCAL_MERGE_PREFETCHED",
                )
                if (showPillToast) {
                    val tone = when (res.outcome) {
                        SyncOutcome.CONFLICT_RESOLVED -> PillToastTone.WARNING
                        SyncOutcome.FAILED -> PillToastTone.ERROR
                        else -> PillToastTone.SUCCESS
                    }
                    val displayToast = if (res.outcome == SyncOutcome.ALREADY_UP_TO_DATE) {
                        context.getString(R.string.sync_pill_already_up_to_date)
                    } else {
                        res.toastMessage
                    }
                    PillToastBus.emit(context, displayToast, tone)
                }
                res
            }

            is OpenPullPlan.OfflineNoOp -> {
                if (showPillToast) {
                    PillToastBus.emit(context, "", PillToastTone.OFFLINE)
                }
                GitSyncResult(
                    outcome = SyncOutcome.FAILED,
                    summary = context.getString(R.string.offline_toast_message),
                    toastMessage = context.getString(R.string.offline_toast_message),
                )
            }

            is OpenPullPlan.EtagFastPathCheck -> {
                if (!NetworkMonitor.isOnline(context)) {
                    if (showPillToast) {
                        PillToastBus.emit(context, "", PillToastTone.OFFLINE)
                    }
                    return GitSyncResult(
                        outcome = SyncOutcome.FAILED,
                        summary = context.getString(R.string.offline_toast_message),
                        toastMessage = context.getString(R.string.offline_toast_message),
                    )
                }
                if (showPillToast && PillToastBus.activeToast.value?.tone != PillToastTone.SYNCING) {
                    PillToastBus.emit(
                        context = context,
                        message = context.getString(R.string.sync_pill_checking_updates),
                        tone = PillToastTone.SYNCING,
                    )
                }
                val token = tokenProvider.freshAccessToken()
                if (token == null) {
                    markAuthExpired()
                    return performSync(SyncTrigger.OBSIDIAN_OPEN, showPillToast)
                }
                val etagToSend = if (plan.sendEtag) settings.remoteCommitEtag else ""
                val (_, check) = checkRemoteHeadWithAuthRetry(
                    initialToken = token,
                    vault = vault,
                    cachedEtag = etagToSend,
                )
                when (check) {
                    is RemoteCommitCheckResult.NotModified -> {
                        val finishMs = System.currentTimeMillis()
                        preferences.updateRemoteCheck(etag = null, timestamp = finishMs)
                        clearAuthExpired()
                        timingStore?.recordEtag304Skip()
                        timingStore?.recordOpenSyncLatency(finishMs - openStartMs)
                        timingStore?.recordTransition(
                            eventType = "OBSIDIAN_OPEN",
                            dirtyState = decisionCtx.dirtyState.name,
                            posture = posture.policyLabel.name,
                            actionTaken = "ETAG_304_SKIP",
                        )
                        if (showPillToast) {
                            PillToastBus.resolveSyncing(context.getString(R.string.sync_pill_already_up_to_date), PillToastTone.SUCCESS)
                        }
                        GitSyncResult(
                            outcome = SyncOutcome.ALREADY_UP_TO_DATE,
                            summary = context.getString(R.string.git_summary_already_origin, vault.defaultBranch),
                            toastMessage = context.getString(R.string.sync_pill_already_up_to_date),
                            commitSha = vault.lastCommitSha,
                            durationMs = finishMs - openStartMs,
                        )
                    }

                    is RemoteCommitCheckResult.NewCommit -> {
                        val now = System.currentTimeMillis()
                        clearAuthExpired()
                        val localMatches = vault.lastCommitSha.isNotBlank() &&
                            check.sha.startsWith(vault.lastCommitSha, ignoreCase = true)
                        preferences.updateRemoteCheck(
                            etag = check.etag,
                            timestamp = now,
                            boundCommitSha = vault.lastCommitSha,
                        )
                        if (localMatches) {
                            timingStore?.recordEtag304Skip()
                            timingStore?.recordOpenSyncLatency(now - openStartMs)
                            if (showPillToast) {
                                PillToastBus.resolveSyncing(context.getString(R.string.sync_pill_already_up_to_date), PillToastTone.SUCCESS)
                            }
                            GitSyncResult(
                                outcome = SyncOutcome.ALREADY_UP_TO_DATE,
                                summary = context.getString(R.string.git_summary_already_origin, vault.defaultBranch),
                                toastMessage = context.getString(R.string.sync_pill_already_up_to_date),
                                commitSha = vault.lastCommitSha,
                                durationMs = now - openStartMs,
                            )
                        } else {
                            timingStore?.recordFullFetch()
                            timingStore?.recordRemoteCommitSeen(now)
                            timingStore?.recordTransition(
                                eventType = "OBSIDIAN_OPEN",
                                dirtyState = decisionCtx.dirtyState.name,
                                posture = posture.policyLabel.name,
                                actionTaken = "FULL_FETCH_PULL",
                            )
                            performSync(SyncTrigger.OBSIDIAN_OPEN, showPillToast)
                        }
                    }

                    is RemoteCommitCheckResult.Unauthorized -> {
                        markAuthExpired()
                        preferences.updateRemoteCheck(etag = null, timestamp = System.currentTimeMillis(), boundCommitSha = "")
                        performSync(SyncTrigger.OBSIDIAN_OPEN, showPillToast)
                    }

                    is RemoteCommitCheckResult.Error -> {
                        timingStore?.recordFullFetch()
                        performSync(SyncTrigger.OBSIDIAN_OPEN, showPillToast)
                    }
                }
            }
        }
    }

    override suspend fun performUnlockPrefetch(): Boolean {
        if (syncMutex.isLocked) return false
        val settings = preferences.currentSettings()
        if (!settings.masterEnabled || !settings.watcherEnabled || !settings.isSignedIn) return false
        val vault = dao.getActiveVault() ?: return false
        if (!File(vault.localPath, ".git").exists()) return false

        val now = System.currentTimeMillis()
        val posture = postureProvider?.currentPosture() ?: EnvironmentPosture()
        val modelSnap = timingStore?.currentSnapshot() ?: com.hypr.obsync.sync.timing.TimingModelSnapshot()
        val decisionCtx = SyncDecisionContext(
            dirtyState = dirtyTracker?.snapshot?.value?.dirtyState ?: VaultDirtyState.UNCERTAIN,
            hasUnpushedCommits = vault.hasUnpushedCommits,
            posture = posture,
            modelSnapshot = modelSnap,
            preset = posture.effectiveTimingPreset,
            nowMs = now,
            lastRemoteCheckMs = settings.lastRemoteCheckTimestamp,
            lastWriteMs = 0L,
            lastCommitSha = vault.lastCommitSha,
            remoteCommitEtag = settings.remoteCommitEtag,
            etagBoundCommitSha = settings.etagBoundCommitSha,
            lastPrefetchSha = settings.lastPrefetchSha,
            lastPrefetchMs = settings.lastPrefetchTimestamp,
            isSessionIdle = true,
        )

        val plan = SyncDecisionEngine.decideUnlockPrefetch(decisionCtx)
        if (plan !is UnlockPrefetchPlan.PrefetchEtag) return false

        val token = tokenProvider.freshAccessToken() ?: run {
            markAuthExpired()
            return false
        }

        val etagToSend = if (plan.sendEtag) settings.remoteCommitEtag else ""
        val (activeToken, check) = checkRemoteHeadWithAuthRetry(
            initialToken = token,
            vault = vault,
            cachedEtag = etagToSend,
        )
        return when (check) {
            is RemoteCommitCheckResult.NotModified -> {
                preferences.updateRemoteCheck(etag = null, timestamp = now)
                clearAuthExpired()
                timingStore?.recordEtag304Skip()
                timingStore?.recordTransition(
                    eventType = "UNLOCK_PREFETCH",
                    posture = posture.policyLabel.name,
                    actionTaken = "ETAG_304_SKIP",
                )
                false
            }

            is RemoteCommitCheckResult.NewCommit -> {
                clearAuthExpired()
                preferences.updateRemoteCheck(
                    etag = check.etag,
                    timestamp = now,
                    boundCommitSha = vault.lastCommitSha,
                )
                val localMatches = vault.lastCommitSha.isNotBlank() &&
                    check.sha.startsWith(vault.lastCommitSha, ignoreCase = true)
                if (!localMatches && check.sha.isNotBlank()) {
                    timingStore?.recordFullFetch()
                    timingStore?.recordRemoteCommitSeen(now)
                    // Warm .git objects only — never touch the working tree until Obsidian opens.
                    val fetched = gitEngine.fetchRemoteTrackingRef(
                        vault = vault,
                        token = activeToken,
                        authorName = settings.authorName,
                        authorEmail = settings.authorEmail,
                        customBinaryPath = settings.customGitBinaryPath,
                    )
                    if (fetched) {
                        preferences.updatePrefetchState(sha = check.sha, timestamp = now)
                        timingStore?.recordTransition(
                            eventType = "UNLOCK_PREFETCH",
                            posture = posture.policyLabel.name,
                            actionTaken = "PREFETCHED_GIT_ONLY",
                        )
                    }
                    fetched
                } else {
                    timingStore?.recordEtag304Skip()
                    false
                }
            }

            is RemoteCommitCheckResult.Unauthorized -> {
                markAuthExpired()
                preferences.updateRemoteCheck(etag = null, timestamp = now, boundCommitSha = "")
                false
            }

            is RemoteCommitCheckResult.Error -> false
        }
    }

    override suspend fun performOptimisticExitPush(
        showPillToast: Boolean,
        checkStatusIfUncertain: Boolean,
        capturedDirtyGeneration: Long?,
    ): GitSyncResult = syncMutex.withLock {
        val settings = preferences.currentSettings()
        if (!settings.masterEnabled) {
            return@withLock GitSyncResult(
                outcome = SyncOutcome.FAILED,
                summary = context.getString(R.string.sync_summary_master_off),
                toastMessage = context.getString(R.string.sync_pill_paused),
            )
        }
        val vault = dao.getActiveVault() ?: return@withLock GitSyncResult(
            outcome = SyncOutcome.FAILED,
            summary = context.getString(R.string.sync_summary_no_vault),
            toastMessage = context.getString(R.string.sync_pill_no_vault),
        )
        val repoDir = File(vault.localPath)
        if (!File(repoDir, ".git").exists()) {
            return@withLock GitSyncResult(
                outcome = SyncOutcome.FAILED,
                summary = context.getString(R.string.sync_summary_clone_missing, vault.localPath),
                toastMessage = context.getString(R.string.sync_pill_clone_missing),
            )
        }

        val gen = capturedDirtyGeneration ?: dirtyTracker?.captureGeneration() ?: 0L

        // Always verify local git status / ahead commits silently before showing any exit pill or waking radio.
        val pending = gitEngine.countPendingChanges(repoDir, settings.customGitBinaryPath)
        dirtyTracker?.syncFromGitStatus(pending, gen)
        val localAhead = if (pending > 0) {
            false
        } else if (vault.hasUnpushedCommits) {
            gitEngine.hasLocalAheadCommits(repoDir, vault.defaultBranch, settings.customGitBinaryPath)
        } else {
            false
        }
        if (pending == 0 && !localAhead) {
            if (vault.hasUnpushedCommits || vault.pendingChangesCount != 0) {
                dao.upsertVault(
                    vault.copy(
                        pendingChangesCount = 0,
                        hasUnpushedCommits = false,
                    ),
                )
            }
            timingStore?.recordCleanExitSkipped()
            if (showPillToast) {
                PillToastBus.dismissSyncing()
            }
            return@withLock GitSyncResult(
                outcome = SyncOutcome.ALREADY_UP_TO_DATE,
                summary = context.getString(R.string.git_summary_already_github),
                toastMessage = context.getString(R.string.git_toast_nothing),
                commitSha = vault.lastCommitSha,
            )
        }

        if (!settings.isSignedIn || !NetworkMonitor.isOnline(context)) {
            return@withLock GitSyncResult(
                outcome = SyncOutcome.FAILED,
                summary = context.getString(R.string.offline_toast_message),
                toastMessage = context.getString(R.string.offline_toast_message),
                hasUnpushedCommits = vault.hasUnpushedCommits,
            )
        }

        val token = tokenProvider.freshAccessToken() ?: run {
            markAuthExpired()
            return@withLock GitSyncResult(
                outcome = SyncOutcome.FAILED,
                summary = context.getString(R.string.sync_summary_session_expired),
                toastMessage = context.getString(R.string.sync_pill_session_expired),
                hasUnpushedCommits = vault.hasUnpushedCommits,
            )
        }

        if (showPillToast) {
            PillToastBus.emit(context, context.getString(R.string.sync_pill_saving_changes), PillToastTone.SYNCING)
        }

        val onPhaseUpdate: (SyncPhase) -> Unit = { phase ->
            _activeSyncPhase.value = phase
            if (showPillToast) {
                val msg = when (phase) {
                    SyncPhase.CHECKING -> null
                    SyncPhase.PULL -> context.getString(R.string.sync_pill_downloading)
                    SyncPhase.PUSH -> context.getString(R.string.sync_pill_saving_changes)
                }
                if (msg != null) {
                    PillToastBus.emit(context, msg, PillToastTone.SYNCING)
                }
            }
        }

        val deviceLabel = Build.MODEL?.takeIf { it.isNotBlank() } ?: "Android"
        _activeSyncPhase.value = SyncPhase.PUSH
        val result = try {
            val firstResult = gitEngine.commitAndPushForObsidianExit(
                vault = vault,
                token = token,
                authorName = settings.authorName,
                authorEmail = settings.authorEmail,
                commitTemplate = settings.commitMessageTemplate,
                deviceLabel = deviceLabel,
                customBinaryPath = settings.customGitBinaryPath,
                tryOptimisticPush = true,
                onPhaseChange = onPhaseUpdate,
            )
            if (isRetryableAuthFailure(firstResult)) {
                val refreshed = tokenProvider.refreshAfterUnauthorized(token)
                if (refreshed != null && refreshed != token) {
                    gitEngine.commitAndPushForObsidianExit(
                        vault = vault,
                        token = refreshed,
                        authorName = settings.authorName,
                        authorEmail = settings.authorEmail,
                        commitTemplate = settings.commitMessageTemplate,
                        deviceLabel = deviceLabel,
                        customBinaryPath = settings.customGitBinaryPath,
                        tryOptimisticPush = true,
                        onPhaseChange = onPhaseUpdate,
                    )
                } else {
                    firstResult
                }
            } else {
                firstResult
            }
        } finally {
            _activeSyncPhase.value = null
        }

        val now = System.currentTimeMillis()
        val updatedSha = result.commitSha.ifBlank { vault.lastCommitSha }
        val nextStatus = when (result.outcome) {
            SyncOutcome.ALREADY_UP_TO_DATE -> VaultSyncStatus.UP_TO_DATE
            SyncOutcome.PULLED, SyncOutcome.PUSHED, SyncOutcome.CLONED -> VaultSyncStatus.SYNCED
            SyncOutcome.CONFLICT_RESOLVED -> VaultSyncStatus.CONFLICT_RESOLVED
            SyncOutcome.FAILED -> VaultSyncStatus.ERROR
        }
        dao.upsertVault(
            vault.copy(
                lastSyncStatus = nextStatus.name,
                lastSyncMessage = result.summary,
                lastSyncTimestamp = now,
                lastCommitSha = updatedSha,
                lastCommitTimestamp = result.commitTimestampMs.takeIf { it > 0L } ?: vault.lastCommitTimestamp,
                pendingChangesCount = result.pendingChangesCount,
                lastErrorMessage = if (result.outcome == SyncOutcome.FAILED) result.summary else "",
                hasUnpushedCommits = result.hasUnpushedCommits,
            ),
        )
        if (result.outcome == SyncOutcome.PUSHED || result.outcome == SyncOutcome.ALREADY_UP_TO_DATE || result.outcome == SyncOutcome.CONFLICT_RESOLVED) {
            // Generation-stamped clearing: only marks CLEAN if no writes happened during push.
            dirtyTracker?.markCleanIfGenerationMatches(gen)
            if (result.outcome == SyncOutcome.PUSHED || result.outcome == SyncOutcome.CONFLICT_RESOLVED) {
                preferences.updateRemoteCheck(etag = null, timestamp = now, boundCommitSha = "")
            } else {
                preferences.updateRemoteCheck(etag = null, timestamp = now)
            }
        }
        recordSyncLog(
            SyncLogEntity(
                vaultName = vault.repoFullName,
                trigger = SyncTrigger.OBSIDIAN_EXIT.name,
                outcome = result.outcome.name,
                summary = result.summary,
                conflictFilesCsv = result.conflictFiles.joinToString("|"),
                rawOutput = result.rawOutput,
                durationMs = result.durationMs,
            ),
        )
        if (showPillToast) {
            if (result.outcome == SyncOutcome.ALREADY_UP_TO_DATE) {
                PillToastBus.dismissSyncing()
            } else {
                val tone = when (result.outcome) {
                    SyncOutcome.CONFLICT_RESOLVED -> PillToastTone.WARNING
                    SyncOutcome.FAILED -> PillToastTone.ERROR
                    else -> PillToastTone.SUCCESS
                }
                val msg = if (result.outcome == SyncOutcome.PUSHED) {
                    context.getString(R.string.sync_pill_changes_saved)
                } else {
                    result.toastMessage
                }
                val emitted = PillToastBus.emit(context, msg, tone)
                if (emitted && tone == PillToastTone.SUCCESS) {
                    tapticEngine?.play(FeedbackCue.CALLOUT, allowHaptics = false)
                }
            }
        }
        result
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

        val token = tokenProvider.freshAccessToken()
        if (token == null) {
            markAuthExpired()
            return false
        }

        val etagTrustworthy = SyncDecisionEngine.isEtagTrustworthy(
            cachedEtag = settings.remoteCommitEtag,
            etagBoundCommitSha = settings.etagBoundCommitSha,
            localCommitSha = vault.lastCommitSha,
        )
        val cachedEtagToSend = if (etagTrustworthy) settings.remoteCommitEtag else ""

        val now = System.currentTimeMillis()
        val (activeToken, check) = checkRemoteHeadWithAuthRetry(
            initialToken = token,
            vault = vault,
            cachedEtag = cachedEtagToSend,
        )
        return when (check) {
            is RemoteCommitCheckResult.NotModified -> {
                preferences.updateRemoteCheck(etag = null, timestamp = now)
                clearAuthExpired()
                timingStore?.recordEtag304Skip()
                false
            }

            is RemoteCommitCheckResult.Unauthorized -> {
                markAuthExpired()
                preferences.updateRemoteCheck(etag = null, timestamp = now, boundCommitSha = "")
                telemetryClient?.recordError(
                    eventType = "sync_auth_expired",
                    message = "Remote commit check returned 401 Unauthorized",
                    level = "warn",
                )
                false
            }

            is RemoteCommitCheckResult.NewCommit -> {
                clearAuthExpired()
                preferences.updateRemoteCheck(
                    etag = check.etag,
                    timestamp = now,
                    boundCommitSha = vault.lastCommitSha,
                )
                val localMatches = vault.lastCommitSha.isNotBlank() &&
                    check.sha.startsWith(vault.lastCommitSha, ignoreCase = true)
                if (!localMatches) {
                    timingStore?.recordFullFetch()
                    timingStore?.recordRemoteCommitSeen(now)
                    if (pullIfChanged) {
                        performSync(trigger = SyncTrigger.REMOTE_UPDATE, showPillToast = showPillToast)
                        true
                    } else {
                        val fetched = gitEngine.fetchRemoteTrackingRef(
                            vault = vault,
                            token = activeToken,
                            authorName = settings.authorName,
                            authorEmail = settings.authorEmail,
                            customBinaryPath = settings.customGitBinaryPath,
                        )
                        if (fetched && check.sha.isNotBlank()) {
                            preferences.updatePrefetchState(sha = check.sha, timestamp = now)
                        }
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

    private suspend fun checkRemoteHeadWithAuthRetry(
        initialToken: String,
        vault: VaultEntity,
        cachedEtag: String,
    ): Pair<String, RemoteCommitCheckResult> {
        val first = gitHubRepository.checkRemoteHeadCommit(
            token = initialToken,
            owner = vault.repoOwner,
            repo = vault.repoName,
            branch = vault.defaultBranch,
            cachedEtag = cachedEtag,
        )
        if (first !is RemoteCommitCheckResult.Unauthorized) return initialToken to first
        val refreshed = tokenProvider.refreshAfterUnauthorized(initialToken) ?: return initialToken to first
        val retry = gitHubRepository.checkRemoteHeadCommit(
            token = refreshed,
            owner = vault.repoOwner,
            repo = vault.repoName,
            branch = vault.defaultBranch,
            cachedEtag = cachedEtag,
        )
        return refreshed to retry
    }

    private fun isRetryableAuthFailure(result: GitSyncResult): Boolean =
        result.outcome == SyncOutcome.FAILED &&
            (
                SyncOrchestrator.isGitAuthFailureOutput(result.rawOutput) ||
                    SyncOrchestrator.isGitAuthFailureOutput(result.summary)
                ) &&
            !result.rawOutput.contains("Write access to repository not granted", ignoreCase = true) &&
            !result.summary.contains("Write access to repository not granted", ignoreCase = true)

    private suspend fun recordSyncLog(log: SyncLogEntity) {
        dao.insertSyncLog(log)
        dao.pruneSyncLogs(MAX_SYNC_LOGS)
    }

    private companion object {
        const val MAX_SYNC_LOGS = 500
    }
}

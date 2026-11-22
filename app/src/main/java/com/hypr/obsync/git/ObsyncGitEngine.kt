package com.hypr.obsync.git

import android.content.Context
import com.hypr.obsync.R
import com.hypr.obsync.data.local.ConflictSnapshotEntity
import com.hypr.obsync.data.local.ConflictSnapshotRepository
import com.hypr.obsync.data.local.SyncOutcome
import com.hypr.obsync.data.local.VaultEntity
import com.hypr.obsync.engine.ConflictInput
import com.hypr.obsync.engine.ConflictResolutionStatus
import com.hypr.obsync.engine.ConflictSource
import com.hypr.obsync.engine.ConflictType
import com.hypr.obsync.engine.ObsyncConflictEngine
import com.hypr.obsync.engine.RepoGitConfigState
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

enum class SyncPhase {
    CHECKING,
    PULL,
    PUSH,
}

data class GitCloneProgress(
    val statusText: String,
    val fraction: Float? = null,
)

data class GitSyncResult(
    val outcome: SyncOutcome,
    val summary: String,
    val toastMessage: String,
    val commitSha: String = "",
    val commitTimestampMs: Long = 0L,
    val pendingChangesCount: Int = 0,
    val conflictFiles: List<String> = emptyList(),
    val rawOutput: String = "",
    val durationMs: Long = 0L,
    val hasUnpushedCommits: Boolean = false,
)

class ObsyncGitEngine(
    private val context: Context,
    private val executor: NativeGitExecutor,
    private val snapshotRepository: ConflictSnapshotRepository? = null,
) {
    private val guard = BulletproofGitGuard(context, executor)
    private val vaultMutex = Mutex()

    suspend fun readRepoGitConfig(repoDir: File, customBinaryPath: String): RepoGitConfigState {
        if (!File(repoDir, ".git").exists()) {
            return RepoGitConfigState(hasActiveVault = false, isLoaded = true)
        }
        return guard.readGitConfig(repoDir, customBinaryPath)
    }

    suspend fun applyHardenedGitConfig(repoDir: File, customBinaryPath: String): RepoGitConfigState {
        if (!File(repoDir, ".git").exists()) {
            return RepoGitConfigState(hasActiveVault = false, isLoaded = true)
        }
        guard.applyHardenedConfig(repoDir, customBinaryPath)
        return guard.readGitConfig(repoDir, customBinaryPath)
    }

    suspend fun cloneRepository(
        cloneUrl: String,
        defaultBranch: String,
        targetDir: File,
        token: String,
        authorName: String,
        authorEmail: String,
        customBinaryPath: String,
        onProgress: ((GitCloneProgress) -> Unit)? = null,
    ): GitSyncResult = vaultMutex.withLock {
        val start = System.currentTimeMillis()
        val transcript = StringBuilder()

        if (!targetDir.exists() && !targetDir.mkdirs()) {
            return@withLock GitSyncResult(
                outcome = SyncOutcome.FAILED,
                summary = context.getString(R.string.git_summary_folder, targetDir.absolutePath),
                toastMessage = context.getString(R.string.git_toast_folder),
                rawOutput = context.getString(R.string.git_error_mkdirs_failed, targetDir.absolutePath),
                durationMs = System.currentTimeMillis() - start,
            )
        }

        val existingEntries = targetDir.listFiles()?.filter { it.name != ".DS_Store" }.orEmpty()
        val hasGit = File(targetDir, ".git").exists()

        if (hasGit) {
            onProgress?.invoke(GitCloneProgress(context.getString(R.string.clone_progress_linking), 0.3f))
            // Re-bind existing .git folder cleanly to origin & defaultBranch
            val prepared = guard.prepareRepo(
                repoDir = targetDir,
                cloneUrl = cloneUrl,
                defaultBranch = defaultBranch,
                token = token,
                authorName = authorName,
                authorEmail = authorEmail,
                customBinaryPath = customBinaryPath,
                transcript = transcript,
            )
            if (!prepared) {
                return@withLock GitSyncResult(
                    outcome = SyncOutcome.FAILED,
                    summary = context.getString(R.string.git_summary_prepare_failed),
                    toastMessage = context.getString(R.string.git_toast_clone_failed),
                    rawOutput = transcript.toString(),
                    durationMs = System.currentTimeMillis() - start,
                )
            }
            onProgress?.invoke(GitCloneProgress(context.getString(R.string.clone_progress_fetching), 0.65f))
            val fetchRes = executor.run(
                targetDir,
                listOf(
                    "fetch",
                    "--progress",
                    "origin",
                    "+refs/heads/$defaultBranch:refs/remotes/origin/$defaultBranch",
                ),
                token,
                authorName,
                authorEmail,
                customBinaryPath,
                onStderrProgress = onProgress?.let { cb ->
                    { line -> parseCloneProgressLine(line)?.let(cb) }
                },
            )
            transcript.appendLine(fetchRes.combinedOutput)
            onProgress?.invoke(GitCloneProgress(context.getString(R.string.clone_progress_finalizing), 0.96f))
            val sha = readHeadSha(targetDir, customBinaryPath)
            val tsMs = readHeadCommitTimestampMs(targetDir, customBinaryPath)
            return@withLock GitSyncResult(
                outcome = if (fetchRes.isSuccess) SyncOutcome.CLONED else SyncOutcome.FAILED,
                summary = if (fetchRes.isSuccess) context.getString(R.string.git_summary_linked) else extractErrorSummary(fetchRes),
                toastMessage = if (fetchRes.isSuccess) context.getString(R.string.git_toast_vault_ready) else context.getString(R.string.git_toast_sync_error),
                commitSha = sha,
                commitTimestampMs = tsMs,
                rawOutput = transcript.toString(),
                durationMs = System.currentTimeMillis() - start,
            )
        }

        if (existingEntries.isEmpty()) {
            onProgress?.invoke(GitCloneProgress(context.getString(R.string.clone_progress_connecting), null))
            // Standard clean native git clone with live progress
            val cloneRes = executor.run(
                workingDir = targetDir.parentFile,
                args = listOf(
                    "clone",
                    "--progress",
                    "--branch",
                    defaultBranch,
                    "--single-branch",
                    cloneUrl,
                    targetDir.absolutePath,
                ),
                token = token,
                authorName = authorName,
                authorEmail = authorEmail,
                customBinaryPath = customBinaryPath,
                timeoutSeconds = 180L,
                onStderrProgress = onProgress?.let { cb ->
                    { line -> parseCloneProgressLine(line)?.let(cb) }
                },
            )
            transcript.appendLine(cloneRes.combinedOutput)

            if (!cloneRes.isSuccess) {
                // Handle empty GitHub repo fallback (no commits on default branch yet)
                val emptyRepo = cloneRes.stderr.contains("Remote branch $defaultBranch not found", ignoreCase = true) ||
                    cloneRes.stderr.contains("did not match any file", ignoreCase = true)
                if (emptyRepo) {
                    onProgress?.invoke(GitCloneProgress(context.getString(R.string.clone_progress_init_empty), 0.85f))
                    return@withLock initEmptyRepoFallback(
                        targetDir = targetDir,
                        cloneUrl = cloneUrl,
                        defaultBranch = defaultBranch,
                        token = token,
                        authorName = authorName,
                        authorEmail = authorEmail,
                        customBinaryPath = customBinaryPath,
                        transcript = transcript,
                        startTime = start,
                    )
                }
                return@withLock GitSyncResult(
                    outcome = SyncOutcome.FAILED,
                    summary = extractErrorSummary(cloneRes),
                    toastMessage = context.getString(R.string.git_toast_clone_failed),
                    rawOutput = transcript.toString(),
                    durationMs = System.currentTimeMillis() - start,
                )
            }

            onProgress?.invoke(GitCloneProgress(context.getString(R.string.clone_progress_finalizing_config), 0.98f))
            guard.prepareRepo(
                repoDir = targetDir,
                cloneUrl = cloneUrl,
                defaultBranch = defaultBranch,
                token = token,
                authorName = authorName,
                authorEmail = authorEmail,
                customBinaryPath = customBinaryPath,
                transcript = transcript,
            )

            val sha = readHeadSha(targetDir, customBinaryPath)
            val tsMs = readHeadCommitTimestampMs(targetDir, customBinaryPath)
            return@withLock GitSyncResult(
                outcome = SyncOutcome.CLONED,
                summary = context.getString(R.string.git_summary_cloned, defaultBranch, targetDir.name),
                toastMessage = context.getString(R.string.git_toast_cloned),
                commitSha = sha,
                commitTimestampMs = tsMs,
                rawOutput = transcript.toString(),
                durationMs = System.currentTimeMillis() - start,
            )
        } else {
            onProgress?.invoke(GitCloneProgress(context.getString(R.string.clone_progress_linking_folder), 0.4f))
            // Non-empty folder selected (existing Obsidian notes) -> init + fetch + attach safely
            return@withLock initEmptyRepoFallback(
                targetDir = targetDir,
                cloneUrl = cloneUrl,
                defaultBranch = defaultBranch,
                token = token,
                authorName = authorName,
                authorEmail = authorEmail,
                customBinaryPath = customBinaryPath,
                transcript = transcript,
                startTime = start,
                fetchAndAttachExisting = true,
            )
        }
    }

    private fun parseCloneProgressLine(rawLine: String): GitCloneProgress? {
        val clean = rawLine.removePrefix("remote:").trim()
        if (clean.isEmpty()) return null
        val percentMatch = PROGRESS_PERCENT_REGEX.find(clean)
        val pct = percentMatch?.groupValues?.getOrNull(1)?.toIntOrNull()?.coerceIn(0, 100)
        val stageFrac = pct?.let { it / 100f }

        return when {
            clean.startsWith("Cloning into", ignoreCase = true) ->
                GitCloneProgress(context.getString(R.string.clone_progress_connecting), null)

            clean.startsWith("Enumerating objects", ignoreCase = true) ->
                GitCloneProgress(context.getString(R.string.clone_progress_enumerating), 0.06f)

            clean.startsWith("Counting objects", ignoreCase = true) ->
                GitCloneProgress(
                    statusText = if (pct != null) {
                        context.getString(R.string.clone_progress_counting, pct)
                    } else {
                        context.getString(R.string.clone_progress_counting_bare)
                    },
                    fraction = stageFrac?.let { 0.06f + it * 0.08f } ?: 0.08f,
                )

            clean.startsWith("Compressing objects", ignoreCase = true) ->
                GitCloneProgress(
                    statusText = if (pct != null) {
                        context.getString(R.string.clone_progress_compressing, pct)
                    } else {
                        context.getString(R.string.clone_progress_compressing_bare)
                    },
                    fraction = stageFrac?.let { 0.14f + it * 0.10f } ?: 0.16f,
                )

            clean.startsWith("Receiving objects", ignoreCase = true) -> {
                val stats = clean.substringAfter("(", "").substringBefore(")", "")
                val label = when {
                    pct != null && stats.isNotBlank() -> context.getString(R.string.clone_progress_receiving_stats, pct, stats)
                    pct != null -> context.getString(R.string.clone_progress_receiving, pct)
                    else -> context.getString(R.string.clone_progress_receiving_bare)
                }
                GitCloneProgress(
                    statusText = label,
                    fraction = stageFrac?.let { 0.24f + it * 0.50f } ?: 0.30f,
                )
            }

            clean.startsWith("Resolving deltas", ignoreCase = true) ->
                GitCloneProgress(
                    statusText = if (pct != null) {
                        context.getString(R.string.clone_progress_resolving, pct)
                    } else {
                        context.getString(R.string.clone_progress_resolving_bare)
                    },
                    fraction = stageFrac?.let { 0.74f + it * 0.14f } ?: 0.78f,
                )

            clean.startsWith("Updating files", ignoreCase = true) ||
                clean.startsWith("Checking out files", ignoreCase = true) ->
                GitCloneProgress(
                    statusText = if (pct != null) {
                        context.getString(R.string.clone_progress_writing, pct)
                    } else {
                        context.getString(R.string.clone_progress_writing_bare)
                    },
                    fraction = stageFrac?.let { 0.88f + it * 0.10f } ?: 0.90f,
                )

            else -> null
        }
    }

    private suspend fun initEmptyRepoFallback(
        targetDir: File,
        cloneUrl: String,
        defaultBranch: String,
        token: String,
        authorName: String,
        authorEmail: String,
        customBinaryPath: String,
        transcript: StringBuilder,
        startTime: Long,
        fetchAndAttachExisting: Boolean = false,
    ): GitSyncResult {
        val initRes = executor.run(
            targetDir,
            listOf("init", "-b", defaultBranch),
            token,
            authorName,
            authorEmail,
            customBinaryPath,
        )
        transcript.appendLine(initRes.combinedOutput)
        if (!initRes.isSuccess) {
            return GitSyncResult(
                outcome = SyncOutcome.FAILED,
                summary = extractErrorSummary(initRes),
                toastMessage = context.getString(R.string.git_toast_clone_failed),
                rawOutput = transcript.toString(),
                durationMs = System.currentTimeMillis() - startTime,
            )
        }

        guard.prepareRepo(
            repoDir = targetDir,
            cloneUrl = cloneUrl,
            defaultBranch = defaultBranch,
            token = token,
            authorName = authorName,
            authorEmail = authorEmail,
            customBinaryPath = customBinaryPath,
            transcript = transcript,
        )

        if (fetchAndAttachExisting) {
            val fetchRes = executor.run(
                targetDir,
                listOf("fetch", "origin", "+refs/heads/$defaultBranch:refs/remotes/origin/$defaultBranch"),
                token,
                authorName,
                authorEmail,
                customBinaryPath,
            )
            transcript.appendLine(fetchRes.combinedOutput)
            val fetchHeadExists = executor.run(
                targetDir,
                listOf("rev-parse", "--verify", "FETCH_HEAD"),
                customBinaryPath = customBinaryPath,
            ).isSuccess
            if (fetchHeadExists) {
                val resetRes = executor.run(
                    targetDir,
                    listOf("reset", "--mixed", "FETCH_HEAD"),
                    customBinaryPath = customBinaryPath,
                )
                transcript.appendLine(resetRes.combinedOutput)
                val checkoutOurs = executor.run(
                    targetDir,
                    listOf("checkout", "--", "."),
                    customBinaryPath = customBinaryPath,
                )
                transcript.appendLine(checkoutOurs.combinedOutput)
            }
        }

        val sha = readHeadSha(targetDir, customBinaryPath)
        val tsMs = readHeadCommitTimestampMs(targetDir, customBinaryPath)
        val pending = countPendingChanges(targetDir, customBinaryPath)
        return GitSyncResult(
            outcome = SyncOutcome.CLONED,
            summary = context.getString(R.string.git_summary_init, defaultBranch),
            toastMessage = context.getString(R.string.git_toast_vault_linked),
            commitSha = sha,
            commitTimestampMs = tsMs,
            pendingChangesCount = pending,
            rawOutput = transcript.toString(),
            durationMs = System.currentTimeMillis() - startTime,
        )
    }

    suspend fun pullForObsidianOpen(
        vault: VaultEntity,
        token: String,
        authorName: String,
        authorEmail: String,
        customBinaryPath: String,
        onPhaseChange: ((SyncPhase) -> Unit)? = null,
    ): GitSyncResult = vaultMutex.withLock {
        onPhaseChange?.invoke(SyncPhase.CHECKING)
        val start = System.currentTimeMillis()
        val repoDir = File(vault.localPath)
        val transcript = StringBuilder()

        if (!guard.prepareRepo(
                repoDir = repoDir,
                cloneUrl = vault.cloneUrl,
                defaultBranch = vault.defaultBranch,
                token = token,
                authorName = authorName,
                authorEmail = authorEmail,
                customBinaryPath = customBinaryPath,
                transcript = transcript,
            )
        ) {
            return@withLock GitSyncResult(
                outcome = SyncOutcome.FAILED,
                summary = context.getString(R.string.git_summary_vault_missing),
                toastMessage = context.getString(R.string.git_toast_vault_not_found),
                rawOutput = transcript.toString(),
                durationMs = System.currentTimeMillis() - start,
            )
        }

        return@withLock executePullLocked(
            repoDir = repoDir,
            defaultBranch = vault.defaultBranch,
            token = token,
            authorName = authorName,
            authorEmail = authorEmail,
            customBinaryPath = customBinaryPath,
            transcript = transcript,
            start = start,
            onPhaseChange = onPhaseChange,
        )
    }

    suspend fun commitAndPushForObsidianExit(
        vault: VaultEntity,
        token: String,
        authorName: String,
        authorEmail: String,
        commitTemplate: String,
        deviceLabel: String,
        customBinaryPath: String,
        tryOptimisticPush: Boolean = false,
        onPhaseChange: ((SyncPhase) -> Unit)? = null,
    ): GitSyncResult = vaultMutex.withLock {
        onPhaseChange?.invoke(SyncPhase.CHECKING)
        val start = System.currentTimeMillis()
        val repoDir = File(vault.localPath)
        val transcript = StringBuilder()

        if (!guard.prepareRepo(
                repoDir = repoDir,
                cloneUrl = vault.cloneUrl,
                defaultBranch = vault.defaultBranch,
                token = token,
                authorName = authorName,
                authorEmail = authorEmail,
                customBinaryPath = customBinaryPath,
                transcript = transcript,
            )
        ) {
            return@withLock GitSyncResult(
                outcome = SyncOutcome.FAILED,
                summary = context.getString(R.string.git_summary_vault_missing),
                toastMessage = context.getString(R.string.git_toast_not_pushed),
                rawOutput = transcript.toString(),
                durationMs = System.currentTimeMillis() - start,
                hasUnpushedCommits = vault.hasUnpushedCommits,
            )
        }

        return@withLock executeCommitAndPushLocked(
            repoDir = repoDir,
            defaultBranch = vault.defaultBranch,
            token = token,
            authorName = authorName,
            authorEmail = authorEmail,
            commitTemplate = commitTemplate,
            deviceLabel = deviceLabel,
            customBinaryPath = customBinaryPath,
            transcript = transcript,
            start = start,
            tryOptimisticPush = tryOptimisticPush,
            onPhaseChange = onPhaseChange,
        )
    }

    /**
     * Merges an already-prefetched `FETCH_HEAD` into the working tree with zero network calls.
     */
    suspend fun mergePrefetchedRemote(
        vault: VaultEntity,
        token: String,
        authorName: String,
        authorEmail: String,
        customBinaryPath: String,
        onPhaseChange: ((SyncPhase) -> Unit)? = null,
    ): GitSyncResult = vaultMutex.withLock {
        onPhaseChange?.invoke(SyncPhase.PULL)
        val start = System.currentTimeMillis()
        val repoDir = File(vault.localPath)
        val transcript = StringBuilder()

        if (!guard.prepareRepo(
                repoDir = repoDir,
                cloneUrl = vault.cloneUrl,
                defaultBranch = vault.defaultBranch,
                token = token,
                authorName = authorName,
                authorEmail = authorEmail,
                customBinaryPath = customBinaryPath,
                transcript = transcript,
            )
        ) {
            return@withLock GitSyncResult(
                outcome = SyncOutcome.FAILED,
                summary = context.getString(R.string.git_summary_vault_missing),
                toastMessage = context.getString(R.string.git_toast_vault_not_found),
                rawOutput = transcript.toString(),
                durationMs = System.currentTimeMillis() - start,
            )
        }

        val fetchHeadRes = executor.run(repoDir, listOf("rev-parse", "--verify", "FETCH_HEAD"), customBinaryPath = customBinaryPath)
        if (!fetchHeadRes.isSuccess) {
            return@withLock executePullLocked(
                repoDir = repoDir,
                defaultBranch = vault.defaultBranch,
                token = token,
                authorName = authorName,
                authorEmail = authorEmail,
                customBinaryPath = customBinaryPath,
                transcript = transcript,
                start = start,
                onPhaseChange = onPhaseChange,
            )
        }

        return@withLock mergeFromFetchHeadLocked(
            repoDir = repoDir,
            defaultBranch = vault.defaultBranch,
            token = token,
            authorName = authorName,
            authorEmail = authorEmail,
            customBinaryPath = customBinaryPath,
            transcript = transcript,
            start = start,
            onPhaseChange = onPhaseChange,
        )
    }

    suspend fun hasLocalAheadCommits(
        repoDir: File,
        defaultBranch: String,
        customBinaryPath: String,
    ): Boolean {
        if (!File(repoDir, ".git").exists()) return false
        val upstream = executor.run(
            repoDir,
            listOf("rev-list", "--count", "refs/remotes/origin/$defaultBranch..HEAD"),
            customBinaryPath = customBinaryPath,
        )
        if (!upstream.isSuccess) return false
        return (upstream.stdout.trim().toIntOrNull() ?: 0) > 0
    }

    suspend fun syncNow(
        vault: VaultEntity,
        token: String,
        authorName: String,
        authorEmail: String,
        commitTemplate: String,
        deviceLabel: String,
        customBinaryPath: String,
        onPhaseChange: ((SyncPhase) -> Unit)? = null,
    ): GitSyncResult = vaultMutex.withLock {
        onPhaseChange?.invoke(SyncPhase.CHECKING)
        val start = System.currentTimeMillis()
        val repoDir = File(vault.localPath)
        val transcript = StringBuilder()

        if (!guard.prepareRepo(
                repoDir = repoDir,
                cloneUrl = vault.cloneUrl,
                defaultBranch = vault.defaultBranch,
                token = token,
                authorName = authorName,
                authorEmail = authorEmail,
                customBinaryPath = customBinaryPath,
                transcript = transcript,
            )
        ) {
            return@withLock GitSyncResult(
                outcome = SyncOutcome.FAILED,
                summary = context.getString(R.string.git_summary_vault_missing),
                toastMessage = context.getString(R.string.git_toast_not_pushed),
                rawOutput = transcript.toString(),
                durationMs = System.currentTimeMillis() - start,
            )
        }

        val pushResult = executeCommitAndPushLocked(
            repoDir = repoDir,
            defaultBranch = vault.defaultBranch,
            token = token,
            authorName = authorName,
            authorEmail = authorEmail,
            commitTemplate = commitTemplate,
            deviceLabel = deviceLabel,
            customBinaryPath = customBinaryPath,
            transcript = transcript,
            start = start,
            onPhaseChange = onPhaseChange,
        )
        return@withLock pushResult
    }

    suspend fun readHeadInfo(repoDir: File, customBinaryPath: String): Pair<String, Long> {
        if (!File(repoDir, ".git").exists()) return "" to 0L
        return readHeadSha(repoDir, customBinaryPath) to readHeadCommitTimestampMs(repoDir, customBinaryPath)
    }

    suspend fun countPendingChanges(repoDir: File, customBinaryPath: String): Int {
        if (!File(repoDir, ".git").exists()) return 0
        val res = executor.run(
            repoDir,
            listOf("status", "--porcelain"),
            customBinaryPath = customBinaryPath,
        )
        if (!res.isSuccess) return 0
        return res.stdout.lines().count { it.isNotBlank() }
    }

    suspend fun fetchRemoteTrackingRef(
        vault: VaultEntity,
        token: String,
        authorName: String,
        authorEmail: String,
        customBinaryPath: String,
    ): Boolean = vaultMutex.withLock {
        val repoDir = File(vault.localPath)
        if (!File(repoDir, ".git").exists()) return@withLock false
        val res = executor.run(
            repoDir,
            listOf("fetch", "origin", "+refs/heads/${vault.defaultBranch}:refs/remotes/origin/${vault.defaultBranch}"),
            token,
            authorName,
            authorEmail,
            customBinaryPath,
        )
        res.isSuccess
    }

    private suspend fun executePullLocked(
        repoDir: File,
        defaultBranch: String,
        token: String,
        authorName: String,
        authorEmail: String,
        customBinaryPath: String,
        transcript: StringBuilder,
        start: Long,
        onPhaseChange: ((SyncPhase) -> Unit)? = null,
    ): GitSyncResult {
        onPhaseChange?.invoke(SyncPhase.CHECKING)
        val fetchRes = executor.run(
            repoDir,
            listOf("fetch", "origin", "+refs/heads/$defaultBranch:refs/remotes/origin/$defaultBranch"),
            token,
            authorName,
            authorEmail,
            customBinaryPath,
        )
        transcript.appendLine(fetchRes.combinedOutput)

        if (!fetchRes.isSuccess) {
            val emptyRemote = fetchRes.stderr.contains("couldn't find remote ref", ignoreCase = true)
            if (emptyRemote) {
                return GitSyncResult(
                    outcome = SyncOutcome.ALREADY_UP_TO_DATE,
                    summary = context.getString(R.string.git_summary_empty_remote),
                    toastMessage = context.getString(R.string.git_toast_already),
                    commitSha = readHeadSha(repoDir, customBinaryPath),
                    pendingChangesCount = countPendingChanges(repoDir, customBinaryPath),
                    rawOutput = transcript.toString(),
                    durationMs = System.currentTimeMillis() - start,
                )
            }
            return GitSyncResult(
                outcome = SyncOutcome.FAILED,
                summary = extractErrorSummary(fetchRes),
                toastMessage = context.getString(R.string.sync_pill_failed),
                commitSha = readHeadSha(repoDir, customBinaryPath),
                pendingChangesCount = countPendingChanges(repoDir, customBinaryPath),
                rawOutput = transcript.toString(),
                durationMs = System.currentTimeMillis() - start,
            )
        }

        val fetchHeadRes = executor.run(repoDir, listOf("rev-parse", "--verify", "FETCH_HEAD"), customBinaryPath = customBinaryPath)
        if (!fetchHeadRes.isSuccess) {
            return GitSyncResult(
                outcome = SyncOutcome.ALREADY_UP_TO_DATE,
                summary = context.getString(R.string.git_summary_already),
                toastMessage = context.getString(R.string.git_toast_already),
                commitSha = readHeadSha(repoDir, customBinaryPath),
                pendingChangesCount = countPendingChanges(repoDir, customBinaryPath),
                rawOutput = transcript.toString(),
                durationMs = System.currentTimeMillis() - start,
            )
        }
        return mergeFromFetchHeadLocked(
            repoDir = repoDir,
            defaultBranch = defaultBranch,
            token = token,
            authorName = authorName,
            authorEmail = authorEmail,
            customBinaryPath = customBinaryPath,
            transcript = transcript,
            start = start,
            onPhaseChange = onPhaseChange,
        )
    }

    private suspend fun mergeFromFetchHeadLocked(
        repoDir: File,
        defaultBranch: String,
        token: String,
        authorName: String,
        authorEmail: String,
        customBinaryPath: String,
        transcript: StringBuilder,
        start: Long,
        onPhaseChange: ((SyncPhase) -> Unit)? = null,
    ): GitSyncResult {
        val localSha = readHeadSha(repoDir, customBinaryPath)

        if (localSha.isEmpty()) {
            onPhaseChange?.invoke(SyncPhase.PULL)
            val coRes = executor.run(
                repoDir,
                listOf("checkout", "-B", defaultBranch, "FETCH_HEAD"),
                customBinaryPath = customBinaryPath,
            )
            transcript.appendLine(coRes.combinedOutput)
            return GitSyncResult(
                outcome = if (coRes.isSuccess) SyncOutcome.PULLED else SyncOutcome.FAILED,
                summary = if (coRes.isSuccess) context.getString(R.string.git_summary_synced_branch, defaultBranch) else extractErrorSummary(coRes),
                toastMessage = if (coRes.isSuccess) context.getString(R.string.git_toast_vault_synced) else context.getString(R.string.sync_pill_failed),
                commitSha = readHeadSha(repoDir, customBinaryPath),
                commitTimestampMs = readHeadCommitTimestampMs(repoDir, customBinaryPath),
                pendingChangesCount = countPendingChanges(repoDir, customBinaryPath),
                rawOutput = transcript.toString(),
                durationMs = System.currentTimeMillis() - start,
            )
        }

        var missingCountRes = executor.run(
            repoDir,
            listOf("rev-list", "--count", "HEAD..@{u}"),
            customBinaryPath = customBinaryPath,
        )
        if (!missingCountRes.isSuccess) {
            missingCountRes = executor.run(
                repoDir,
                listOf("rev-list", "--count", "HEAD..refs/remotes/origin/$defaultBranch"),
                customBinaryPath = customBinaryPath,
            )
        }
        val missingCount = if (missingCountRes.isSuccess) {
            missingCountRes.stdout.trim().toIntOrNull() ?: 0
        } else {
            val fetchCountRes = executor.run(
                repoDir,
                listOf("rev-list", "--count", "HEAD..FETCH_HEAD"),
                customBinaryPath = customBinaryPath,
            )
            fetchCountRes.stdout.trim().toIntOrNull() ?: 0
        }

        if (missingCount <= 0) {
            return GitSyncResult(
                outcome = SyncOutcome.ALREADY_UP_TO_DATE,
                summary = context.getString(R.string.git_summary_already_origin, defaultBranch),
                toastMessage = context.getString(R.string.git_toast_already),
                commitSha = localSha,
                commitTimestampMs = readHeadCommitTimestampMs(repoDir, customBinaryPath),
                pendingChangesCount = countPendingChanges(repoDir, customBinaryPath),
                rawOutput = transcript.toString(),
                durationMs = System.currentTimeMillis() - start,
            )
        }

        onPhaseChange?.invoke(SyncPhase.PULL)
        val statusRes = executor.run(repoDir, listOf("status", "--porcelain"), customBinaryPath = customBinaryPath)
        val hasDirtyWorktree = statusRes.stdout.isNotBlank()
        var stashed = false
        if (hasDirtyWorktree) {
            val stashRes = executor.run(
                repoDir,
                listOf("stash", "push", "-u", "-m", "obsync-pre-pull"),
                customBinaryPath = customBinaryPath,
            )
            transcript.appendLine(stashRes.combinedOutput)
            stashed = stashRes.isSuccess && !stashRes.stdout.contains("No local changes", ignoreCase = true)
        }

        // Rebase-first pull for clean linear history; safely abort & fall back to classified merge on conflict
        val rebaseRes = executor.run(
            repoDir,
            listOf("rebase", "FETCH_HEAD"),
            token,
            authorName,
            authorEmail,
            customBinaryPath,
        )
        transcript.appendLine(rebaseRes.combinedOutput)

        val conflictFiles = mutableListOf<String>()
        if (!rebaseRes.isSuccess) {
            transcript.appendLine("[obsync-engine] Rebase hit conflict; aborting cleanly for zero-loss classification.")
            executor.run(repoDir, listOf("rebase", "--abort"), customBinaryPath = customBinaryPath)
            val mergeRes = executor.run(
                repoDir,
                listOf("merge", "--no-edit", "FETCH_HEAD"),
                token,
                authorName,
                authorEmail,
                customBinaryPath,
            )
            transcript.appendLine(mergeRes.combinedOutput)
            if (!mergeRes.isSuccess) {
                conflictFiles += resolveMergeConflictsAutomatically(
                    repoDir = repoDir,
                    authorName = authorName,
                    authorEmail = authorEmail,
                    customBinaryPath = customBinaryPath,
                    transcript = transcript,
                )
            }
        }

        if (stashed) {
            val popRes = executor.run(repoDir, listOf("stash", "pop"), customBinaryPath = customBinaryPath)
            transcript.appendLine(popRes.combinedOutput)
            if (!popRes.isSuccess) {
                conflictFiles += resolveMergeConflictsAutomatically(
                    repoDir = repoDir,
                    authorName = authorName,
                    authorEmail = authorEmail,
                    customBinaryPath = customBinaryPath,
                    transcript = transcript,
                    commitResolution = false,
                    isStashPopConflict = true,
                )
                executor.run(repoDir, listOf("stash", "drop"), customBinaryPath = customBinaryPath)
            }
        }

        val outcome = if (conflictFiles.isNotEmpty()) SyncOutcome.CONFLICT_RESOLVED else SyncOutcome.PULLED
        val toast = if (conflictFiles.isNotEmpty()) {
            context.getString(R.string.git_toast_synced_conflict)
        } else {
            context.getString(R.string.git_toast_vault_synced)
        }
        val summary = if (conflictFiles.isNotEmpty()) {
            context.resources.getQuantityString(
                R.plurals.git_summary_pulled_conflicts,
                conflictFiles.size,
                conflictFiles.size,
            )
        } else {
            context.getString(R.string.git_summary_pulled, defaultBranch)
        }

        return GitSyncResult(
            outcome = outcome,
            summary = summary,
            toastMessage = toast,
            commitSha = readHeadSha(repoDir, customBinaryPath),
            commitTimestampMs = readHeadCommitTimestampMs(repoDir, customBinaryPath),
            pendingChangesCount = countPendingChanges(repoDir, customBinaryPath),
            conflictFiles = conflictFiles,
            rawOutput = transcript.toString(),
            durationMs = System.currentTimeMillis() - start,
        )
    }

    private suspend fun executeCommitAndPushLocked(
        repoDir: File,
        defaultBranch: String,
        token: String,
        authorName: String,
        authorEmail: String,
        commitTemplate: String,
        deviceLabel: String,
        customBinaryPath: String,
        transcript: StringBuilder,
        start: Long,
        tryOptimisticPush: Boolean = false,
        onPhaseChange: ((SyncPhase) -> Unit)? = null,
    ): GitSyncResult {
        val statusRes = executor.run(repoDir, listOf("status", "--porcelain"), customBinaryPath = customBinaryPath)
        val hasLocalChanges = statusRes.stdout.isNotBlank()
        var committedNow = false

        if (hasLocalChanges) {
            val addRes = executor.run(repoDir, listOf("add", "-A"), customBinaryPath = customBinaryPath)
            transcript.appendLine(addRes.combinedOutput)
            if (!addRes.isSuccess) {
                return GitSyncResult(
                    outcome = SyncOutcome.FAILED,
                    summary = extractErrorSummary(addRes),
                    toastMessage = context.getString(R.string.git_toast_not_pushed),
                    rawOutput = transcript.toString(),
                    durationMs = System.currentTimeMillis() - start,
                )
            }

            val commitMsg = formatCommitMessage(commitTemplate, deviceLabel)
            val commitRes = executor.run(
                repoDir,
                listOf("commit", "-m", commitMsg),
                token,
                authorName,
                authorEmail,
                customBinaryPath,
            )
            transcript.appendLine(commitRes.combinedOutput)
            if (commitRes.isSuccess) {
                committedNow = true
            } else if (!commitRes.stdout.contains("nothing to commit", ignoreCase = true)) {
                return GitSyncResult(
                    outcome = SyncOutcome.FAILED,
                    summary = extractErrorSummary(commitRes),
                    toastMessage = context.getString(R.string.git_toast_not_pushed),
                    rawOutput = transcript.toString(),
                    durationMs = System.currentTimeMillis() - start,
                )
            }
        }

        val localSha = readHeadSha(repoDir, customBinaryPath)
        if (localSha.isEmpty()) {
            return GitSyncResult(
                outcome = SyncOutcome.ALREADY_UP_TO_DATE,
                summary = context.getString(R.string.git_summary_no_notes),
                toastMessage = context.getString(R.string.git_toast_nothing),
                rawOutput = transcript.toString(),
                durationMs = System.currentTimeMillis() - start,
            )
        }

        val localAhead = committedNow || hasLocalAheadCommits(repoDir, defaultBranch, customBinaryPath)

        // Optimistic push fast-path: skip the pre-push fetch when we already have local commits.
        // If GitHub rejects as non-fast-forward, fall straight through to fetch + merge + push.
        if (tryOptimisticPush && localAhead) {
            onPhaseChange?.invoke(SyncPhase.PUSH)
            val optimisticPush = executor.run(
                repoDir,
                listOf("push", "-u", "origin", "$defaultBranch:$defaultBranch"),
                token,
                authorName,
                authorEmail,
                customBinaryPath,
            )
            transcript.appendLine(optimisticPush.combinedOutput)
            if (optimisticPush.isSuccess) {
                return GitSyncResult(
                    outcome = SyncOutcome.PUSHED,
                    summary = context.getString(R.string.git_summary_pushed, defaultBranch),
                    toastMessage = context.getString(R.string.git_toast_pushed),
                    commitSha = readHeadSha(repoDir, customBinaryPath),
                    commitTimestampMs = readHeadCommitTimestampMs(repoDir, customBinaryPath),
                    pendingChangesCount = countPendingChanges(repoDir, customBinaryPath),
                    rawOutput = transcript.toString(),
                    durationMs = System.currentTimeMillis() - start,
                    hasUnpushedCommits = false,
                )
            }
            val rejectedNonFastForward = optimisticPush.stderr.contains("non-fast-forward", ignoreCase = true) ||
                optimisticPush.stderr.contains("fetch first", ignoreCase = true) ||
                optimisticPush.stderr.contains("rejected", ignoreCase = true)
            if (!rejectedNonFastForward) {
                return GitSyncResult(
                    outcome = SyncOutcome.FAILED,
                    summary = extractErrorSummary(optimisticPush),
                    toastMessage = context.getString(R.string.git_toast_not_pushed),
                    commitSha = localSha,
                    commitTimestampMs = readHeadCommitTimestampMs(repoDir, customBinaryPath),
                    pendingChangesCount = countPendingChanges(repoDir, customBinaryPath),
                    rawOutput = transcript.toString(),
                    durationMs = System.currentTimeMillis() - start,
                    hasUnpushedCommits = true,
                )
            }
        }

        // Fetch remote to check for incoming updates before pulling/pushing
        onPhaseChange?.invoke(SyncPhase.CHECKING)
        val fetchRes = executor.run(
            repoDir,
            listOf("fetch", "origin", "+refs/heads/$defaultBranch:refs/remotes/origin/$defaultBranch"),
            token,
            authorName,
            authorEmail,
            customBinaryPath,
        )
        transcript.appendLine(fetchRes.combinedOutput)

        val conflictFiles = mutableListOf<String>()
        var remoteMovedAhead = false

        if (fetchRes.isSuccess) {
            val remoteShaRes = executor.run(
                repoDir,
                listOf("rev-parse", "--verify", "FETCH_HEAD"),
                customBinaryPath = customBinaryPath,
            )
            if (remoteShaRes.isSuccess) {
                val remoteSha = remoteShaRes.stdout.trim()
                val aheadRes = executor.run(
                    repoDir,
                    listOf("rev-list", "--count", "$remoteSha..$localSha"),
                    customBinaryPath = customBinaryPath,
                )
                val behindRes = executor.run(
                    repoDir,
                    listOf("rev-list", "--count", "$localSha..$remoteSha"),
                    customBinaryPath = customBinaryPath,
                )
                val aheadCount = aheadRes.stdout.trim().toIntOrNull() ?: 0
                val behindCount = behindRes.stdout.trim().toIntOrNull() ?: 0

                if (aheadCount == 0 && behindCount == 0 && !committedNow) {
                    return GitSyncResult(
                        outcome = SyncOutcome.ALREADY_UP_TO_DATE,
                        summary = context.getString(R.string.git_summary_already_github),
                        toastMessage = context.getString(R.string.git_toast_nothing),
                        commitSha = localSha,
                        commitTimestampMs = readHeadCommitTimestampMs(repoDir, customBinaryPath),
                        pendingChangesCount = countPendingChanges(repoDir, customBinaryPath),
                        rawOutput = transcript.toString(),
                        durationMs = System.currentTimeMillis() - start,
                    )
                }

                if (behindCount > 0) {
                    remoteMovedAhead = true
                    onPhaseChange?.invoke(SyncPhase.PULL)
                    val mergeRes = executor.run(
                        repoDir,
                        listOf("merge", "--no-edit", "FETCH_HEAD"),
                        token,
                        authorName,
                        authorEmail,
                        customBinaryPath,
                    )
                    transcript.appendLine(mergeRes.combinedOutput)
                    if (!mergeRes.isSuccess) {
                        conflictFiles += resolveMergeConflictsAutomatically(
                            repoDir = repoDir,
                            authorName = authorName,
                            authorEmail = authorEmail,
                            customBinaryPath = customBinaryPath,
                            transcript = transcript,
                        )
                    }
                }

                if (aheadCount == 0 && !committedNow && remoteMovedAhead) {
                    val outcome = if (conflictFiles.isNotEmpty()) SyncOutcome.CONFLICT_RESOLVED else SyncOutcome.PULLED
                    return GitSyncResult(
                        outcome = outcome,
                        summary = context.getString(R.string.git_summary_pulled_remote, defaultBranch),
                        toastMessage = if (conflictFiles.isNotEmpty()) {
                            context.getString(R.string.git_toast_synced_conflict)
                        } else {
                            context.getString(R.string.git_toast_vault_synced)
                        },
                        commitSha = readHeadSha(repoDir, customBinaryPath),
                        commitTimestampMs = readHeadCommitTimestampMs(repoDir, customBinaryPath),
                        pendingChangesCount = countPendingChanges(repoDir, customBinaryPath),
                        conflictFiles = conflictFiles,
                        rawOutput = transcript.toString(),
                        durationMs = System.currentTimeMillis() - start,
                    )
                }
            }
        } else {
            val emptyRemote = fetchRes.stderr.contains("couldn't find remote ref", ignoreCase = true)
            if (!emptyRemote) {
                return GitSyncResult(
                    outcome = SyncOutcome.FAILED,
                    summary = extractErrorSummary(fetchRes),
                    toastMessage = context.getString(R.string.git_toast_not_pushed),
                    commitSha = localSha,
                    pendingChangesCount = countPendingChanges(repoDir, customBinaryPath),
                    rawOutput = transcript.toString(),
                    durationMs = System.currentTimeMillis() - start,
                    hasUnpushedCommits = localAhead,
                )
            }
        }

        // Push to locked origin & defaultBranch
        onPhaseChange?.invoke(SyncPhase.PUSH)
        val pushRes = executor.run(
            repoDir,
            listOf("push", "-u", "origin", "$defaultBranch:$defaultBranch"),
            token,
            authorName,
            authorEmail,
            customBinaryPath,
        )
        transcript.appendLine(pushRes.combinedOutput)

        if (!pushRes.isSuccess) {
            return GitSyncResult(
                outcome = SyncOutcome.FAILED,
                summary = extractErrorSummary(pushRes),
                toastMessage = context.getString(R.string.git_toast_not_pushed),
                commitSha = readHeadSha(repoDir, customBinaryPath),
                commitTimestampMs = readHeadCommitTimestampMs(repoDir, customBinaryPath),
                pendingChangesCount = countPendingChanges(repoDir, customBinaryPath),
                rawOutput = transcript.toString(),
                durationMs = System.currentTimeMillis() - start,
                hasUnpushedCommits = true,
            )
        }

        val finalOutcome = if (conflictFiles.isNotEmpty()) SyncOutcome.CONFLICT_RESOLVED else SyncOutcome.PUSHED
        val finalToast = if (conflictFiles.isNotEmpty()) {
            context.getString(R.string.git_toast_pushed_conflict)
        } else {
            context.getString(R.string.git_toast_pushed)
        }
        val finalSummary = if (conflictFiles.isNotEmpty()) {
            context.resources.getQuantityString(
                R.plurals.git_summary_pushed_conflicts,
                conflictFiles.size,
                conflictFiles.size,
            )
        } else {
            context.getString(R.string.git_summary_pushed, defaultBranch)
        }

        return GitSyncResult(
            outcome = finalOutcome,
            summary = finalSummary,
            toastMessage = finalToast,
            commitSha = readHeadSha(repoDir, customBinaryPath),
            commitTimestampMs = readHeadCommitTimestampMs(repoDir, customBinaryPath),
            pendingChangesCount = countPendingChanges(repoDir, customBinaryPath),
            conflictFiles = conflictFiles,
            rawOutput = transcript.toString(),
            durationMs = System.currentTimeMillis() - start,
        )
    }

    /**
     * Automatically resolves merge collisions without leaving conflict markers in Obsidian:
     * keeps local edits in the primary file and writes incoming remote content
     * to `<filename>.sync-conflict-<timestamp>.<ext>`.
     *
     * Note: during `git merge`, `:2` (`--ours`) is local and `:3` (`--theirs`) is incoming remote.
     * During `git stash pop` after a merge, `:2` (`--ours`) is remote HEAD and `:3` (`--theirs`) is stashed local.
     */
    private suspend fun resolveMergeConflictsAutomatically(
        repoDir: File,
        authorName: String,
        authorEmail: String,
        customBinaryPath: String,
        transcript: StringBuilder,
        commitResolution: Boolean = true,
        isStashPopConflict: Boolean = false,
    ): List<String> {
        val statusRes = executor.run(
            repoDir,
            listOf("status", "--porcelain"),
            customBinaryPath = customBinaryPath,
        )
        val unmergedStatusByPath = mutableMapOf<String, String>()
        for (line in statusRes.stdout.lines()) {
            if (line.length < 4) continue
            val xy = line.substring(0, 2)
            val isUnmerged = xy in setOf("DD", "AU", "UD", "UA", "DU", "AA", "UU")
            if (!isUnmerged) continue
            val rawPath = line.substring(3).trim().trim('"')
            val path = if (rawPath.contains(" -> ")) rawPath.substringAfter(" -> ").trim() else rawPath
            if (path.isNotEmpty()) unmergedStatusByPath[path] = xy
        }

        val unmergedRes = executor.run(
            repoDir,
            listOf("diff", "--name-only", "--diff-filter=U"),
            customBinaryPath = customBinaryPath,
        )
        val conflictedPaths = (
            unmergedRes.stdout.lines().map { it.trim() }.filter { it.isNotEmpty() } +
                unmergedStatusByPath.keys
            ).distinct()
        if (conflictedPaths.isEmpty()) return emptyList()

        // During `git merge`, `:2` is local (ours) and `:3` is incoming remote (theirs).
        // During `git stash pop` after a merge, `:2` is remote HEAD and `:3` is stashed local.
        val localStage = if (isStashPopConflict) ":3" else ":2"
        val remoteStage = if (isStashPopConflict) ":2" else ":3"
        val keepLocalFlag = if (isStashPopConflict) "--theirs" else "--ours"
        val fallbackFlag = if (isStashPopConflict) "--ours" else "--theirs"

        val stamp = SimpleDateFormat("yyyyMMdd-HHmmss", Locale.US).format(Date())
        val createdCopies = mutableListOf<String>()

        for (relPath in conflictedPaths) {
            val xy = unmergedStatusByPath[relPath] ?: "UU"
            val baseShow = executor.run(repoDir, listOf("show", ":1:$relPath"), customBinaryPath = customBinaryPath)
            val localShow = executor.run(repoDir, listOf("show", "$localStage:$relPath"), customBinaryPath = customBinaryPath)
            val remoteShow = executor.run(repoDir, listOf("show", "$remoteStage:$relPath"), customBinaryPath = customBinaryPath)

            val primaryFile = File(repoDir, relPath)
            val diskFallback = if (primaryFile.exists() && primaryFile.isFile) {
                runCatching { primaryFile.readText() }.getOrNull()
            } else {
                null
            }

            val isBinary = ObsyncConflictEngine.isBinaryPath(relPath)
            val input = ConflictInput(
                filePath = relPath,
                baseContent = if (baseShow.isSuccess) baseShow.stdout else null,
                currentContent = if (localShow.isSuccess) localShow.stdout else diskFallback,
                incomingContent = if (remoteShow.isSuccess) remoteShow.stdout else null,
                isDeletedOnRemote = if (isStashPopConflict) xy == "DU" else xy == "UD",
                isDeletedLocally = if (isStashPopConflict) xy == "UD" else xy == "DU",
                isBothAdded = xy == "AA",
                isBinary = isBinary,
                autoNormalizeLineEndings = true,
            )
            val plan = ObsyncConflictEngine.analyzeAndResolve(input)

            // Record safety snapshot BEFORE modifying any working tree file
            val snapshotEntity = ConflictSnapshotEntity(
                source = ConflictSource.VAULT.name,
                filePath = plan.targetPath,
                secondaryPath = plan.secondaryFilePath,
                vaultRootPath = repoDir.absolutePath,
                conflictType = plan.conflictType.name,
                status = plan.status.name,
                strategyLabel = plan.strategyLabel,
                summary = plan.summary,
                baseContent = input.baseContent.orEmpty(),
                currentContent = input.currentContent.orEmpty(),
                incomingContent = input.incomingContent.orEmpty(),
                resolvedContent = plan.resolvedContent,
                isBinary = isBinary,
                createdAtMs = System.currentTimeMillis(),
                resolvedAtMs = if (plan.status == ConflictResolutionStatus.AUTO_RESOLVED) System.currentTimeMillis() else 0L,
                canUndo = true,
            )
            runCatching { snapshotRepository?.recordSnapshot(snapshotEntity) }

            if (plan.status == ConflictResolutionStatus.AUTO_RESOLVED && !isBinary) {
                if (plan.conflictType == ConflictType.DELETE_EDIT && plan.resolvedContent.isEmpty()) {
                    if (primaryFile.exists()) primaryFile.delete()
                    executor.run(repoDir, listOf("rm", "--", relPath), customBinaryPath = customBinaryPath)
                } else {
                    primaryFile.parentFile?.mkdirs()
                    primaryFile.writeText(plan.resolvedContent)
                    executor.run(repoDir, listOf("add", "--", relPath), customBinaryPath = customBinaryPath)
                }
                transcript.appendLine("[obsync-engine] Auto-resolved $relPath (${plan.strategyLabel})")
            } else {
                // Tricky conflict: preserve local in primary file, save incoming copy, and queue for review
                if (remoteShow.isSuccess) {
                    val conflictRelPath = buildConflictCopyPath(relPath, stamp)
                    val destFile = File(repoDir, conflictRelPath)
                    destFile.parentFile?.mkdirs()
                    destFile.writeText(remoteShow.stdout)
                    createdCopies.add(conflictRelPath)
                    transcript.appendLine(
                        context.getString(R.string.git_conflict_saved_incoming, conflictRelPath),
                    )
                }

                val localRes = executor.run(
                    repoDir,
                    listOf("checkout", keepLocalFlag, "--", relPath),
                    customBinaryPath = customBinaryPath,
                )
                if (!localRes.isSuccess) {
                    executor.run(
                        repoDir,
                        listOf("checkout", fallbackFlag, "--", relPath),
                        customBinaryPath = customBinaryPath,
                    )
                }
                executor.run(repoDir, listOf("add", "--", relPath), customBinaryPath = customBinaryPath)
                transcript.appendLine("[obsync-engine] Queued $relPath for review (${plan.strategyLabel})")
            }
        }

        if (createdCopies.isNotEmpty()) {
            executor.run(repoDir, listOf("add", "-A"), customBinaryPath = customBinaryPath)
        }

        if (commitResolution) {
            val commitRes = executor.run(
                repoDir,
                listOf("commit", "--no-edit", "-m", "obsync: resolved conflicts ($stamp)"),
                authorName = authorName,
                authorEmail = authorEmail,
                customBinaryPath = customBinaryPath,
            )
            transcript.appendLine(commitRes.combinedOutput)
        }

        return createdCopies
    }

    internal fun buildConflictCopyPath(originalRelPath: String, stamp: String): String =
        com.hypr.obsync.engine.ConflictFileUtils.buildConflictCopyPath(originalRelPath, stamp)

    private suspend fun readHeadSha(repoDir: File, customBinaryPath: String): String {
        val res = executor.run(repoDir, listOf("rev-parse", "--short", "HEAD"), customBinaryPath = customBinaryPath)
        return if (res.isSuccess) res.stdout.trim() else ""
    }

    private suspend fun readHeadCommitTimestampMs(repoDir: File, customBinaryPath: String): Long {
        val res = executor.run(repoDir, listOf("log", "-1", "--format=%ct"), customBinaryPath = customBinaryPath)
        if (!res.isSuccess) return 0L
        val seconds = res.stdout.trim().toLongOrNull() ?: return 0L
        return seconds * 1000L
    }

    private fun formatCommitMessage(template: String, deviceLabel: String): String {
        val ts = SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.US).format(Date())
        return template
            .replace("{timestamp}", ts)
            .replace("{device}", deviceLabel)
            .ifBlank { "vault sync: $ts" }
    }

    private fun extractErrorSummary(res: GitCommandResult): String {
        val lines = (res.stderr + "\n" + res.stdout)
            .lines()
            .map { it.trim() }
            .filter { it.isNotEmpty() }
        val fatal = lines.firstOrNull { it.startsWith("fatal:", ignoreCase = true) || it.startsWith("error:", ignoreCase = true) }
        return (fatal ?: lines.lastOrNull() ?: context.getString(R.string.git_exit_code, res.exitCode)).take(140)
    }

    private companion object {
        val PROGRESS_PERCENT_REGEX = Regex("""(\d{1,3})%""")
    }
}

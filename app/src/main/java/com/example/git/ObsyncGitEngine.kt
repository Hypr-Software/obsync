package com.example.git

import com.example.data.local.SyncOutcome
import com.example.data.local.VaultEntity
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
)

class ObsyncGitEngine(
    private val executor: NativeGitExecutor,
) {
    private val guard = BulletproofGitGuard(executor)
    private val vaultMutex = Mutex()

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
                summary = "Cannot create folder ${targetDir.absolutePath}",
                toastMessage = "Obsync · Cannot access folder",
                rawOutput = "mkdirs failed for ${targetDir.absolutePath}",
                durationMs = System.currentTimeMillis() - start,
            )
        }

        val existingEntries = targetDir.listFiles()?.filter { it.name != ".DS_Store" }.orEmpty()
        val hasGit = File(targetDir, ".git").exists()

        if (hasGit) {
            onProgress?.invoke(GitCloneProgress("Linking existing repository...", 0.3f))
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
                    summary = "Failed preparing existing Git repository.",
                    toastMessage = "Obsync · Clone failed",
                    rawOutput = transcript.toString(),
                    durationMs = System.currentTimeMillis() - start,
                )
            }
            onProgress?.invoke(GitCloneProgress("Fetching updates from GitHub...", 0.65f))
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
            onProgress?.invoke(GitCloneProgress("Finalizing vault...", 0.96f))
            val sha = readHeadSha(targetDir, customBinaryPath)
            val tsMs = readHeadCommitTimestampMs(targetDir, customBinaryPath)
            return@withLock GitSyncResult(
                outcome = if (fetchRes.isSuccess) SyncOutcome.CLONED else SyncOutcome.FAILED,
                summary = if (fetchRes.isSuccess) "Linked existing vault repository" else extractErrorSummary(fetchRes),
                toastMessage = if (fetchRes.isSuccess) "Obsync · Vault ready" else "Obsync · Sync error",
                commitSha = sha,
                commitTimestampMs = tsMs,
                rawOutput = transcript.toString(),
                durationMs = System.currentTimeMillis() - start,
            )
        }

        if (existingEntries.isEmpty()) {
            onProgress?.invoke(GitCloneProgress("Connecting to GitHub...", null))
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
                    onProgress?.invoke(GitCloneProgress("Initializing empty repository...", 0.85f))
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
                    toastMessage = "Obsync · Clone failed",
                    rawOutput = transcript.toString(),
                    durationMs = System.currentTimeMillis() - start,
                )
            }

            onProgress?.invoke(GitCloneProgress("Finalizing vault configuration...", 0.98f))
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
                summary = "Cloned $defaultBranch to ${targetDir.name}",
                toastMessage = "Obsync · Repository cloned",
                commitSha = sha,
                commitTimestampMs = tsMs,
                rawOutput = transcript.toString(),
                durationMs = System.currentTimeMillis() - start,
            )
        } else {
            onProgress?.invoke(GitCloneProgress("Linking existing vault folder...", 0.4f))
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
                GitCloneProgress("Connecting to GitHub...", null)

            clean.startsWith("Enumerating objects", ignoreCase = true) ->
                GitCloneProgress("Enumerating objects...", 0.06f)

            clean.startsWith("Counting objects", ignoreCase = true) ->
                GitCloneProgress(
                    statusText = if (pct != null) "Counting objects · $pct%" else "Counting objects...",
                    fraction = stageFrac?.let { 0.06f + it * 0.08f } ?: 0.08f,
                )

            clean.startsWith("Compressing objects", ignoreCase = true) ->
                GitCloneProgress(
                    statusText = if (pct != null) "Compressing objects · $pct%" else "Compressing objects...",
                    fraction = stageFrac?.let { 0.14f + it * 0.10f } ?: 0.16f,
                )

            clean.startsWith("Receiving objects", ignoreCase = true) -> {
                val stats = clean.substringAfter("(", "").substringBefore(")", "")
                val label = when {
                    pct != null && stats.isNotBlank() -> "Receiving objects · $pct% ($stats)"
                    pct != null -> "Receiving objects · $pct%"
                    else -> "Receiving objects..."
                }
                GitCloneProgress(
                    statusText = label,
                    fraction = stageFrac?.let { 0.24f + it * 0.50f } ?: 0.30f,
                )
            }

            clean.startsWith("Resolving deltas", ignoreCase = true) ->
                GitCloneProgress(
                    statusText = if (pct != null) "Resolving deltas · $pct%" else "Resolving deltas...",
                    fraction = stageFrac?.let { 0.74f + it * 0.14f } ?: 0.78f,
                )

            clean.startsWith("Updating files", ignoreCase = true) ||
                clean.startsWith("Checking out files", ignoreCase = true) ->
                GitCloneProgress(
                    statusText = if (pct != null) "Writing vault files · $pct%" else "Writing vault files...",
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
                toastMessage = "Obsync · Clone failed",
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
            summary = "Initialized & linked vault on $defaultBranch",
            toastMessage = "Obsync · Vault linked",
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
                summary = "Vault repository missing or inaccessible.",
                toastMessage = "Sync failed · Vault not found",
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
                summary = "Vault repository missing or inaccessible.",
                toastMessage = "Sync failed · Changes not pushed",
                rawOutput = transcript.toString(),
                durationMs = System.currentTimeMillis() - start,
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
            onPhaseChange = onPhaseChange,
        )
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
                summary = "Vault repository missing or inaccessible.",
                toastMessage = "Sync failed · Changes not pushed",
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
                    summary = "Remote repository is empty; nothing to pull",
                    toastMessage = "Already up to date",
                    commitSha = readHeadSha(repoDir, customBinaryPath),
                    pendingChangesCount = countPendingChanges(repoDir, customBinaryPath),
                    rawOutput = transcript.toString(),
                    durationMs = System.currentTimeMillis() - start,
                )
            }
            return GitSyncResult(
                outcome = SyncOutcome.FAILED,
                summary = extractErrorSummary(fetchRes),
                toastMessage = "Sync failed",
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
                summary = "Already up to date",
                toastMessage = "Already up to date",
                commitSha = readHeadSha(repoDir, customBinaryPath),
                pendingChangesCount = countPendingChanges(repoDir, customBinaryPath),
                rawOutput = transcript.toString(),
                durationMs = System.currentTimeMillis() - start,
            )
        }
        val localSha = readHeadSha(repoDir, customBinaryPath)

        if (localSha.isEmpty()) {
            onPhaseChange?.invoke(SyncPhase.PULL)
            // Unborn local branch, checkout FETCH_HEAD onto defaultBranch
            val coRes = executor.run(
                repoDir,
                listOf("checkout", "-B", defaultBranch, "FETCH_HEAD"),
                customBinaryPath = customBinaryPath,
            )
            transcript.appendLine(coRes.combinedOutput)
            return GitSyncResult(
                outcome = if (coRes.isSuccess) SyncOutcome.PULLED else SyncOutcome.FAILED,
                summary = if (coRes.isSuccess) "Synced remote branch $defaultBranch" else extractErrorSummary(coRes),
                toastMessage = if (coRes.isSuccess) "Vault synced" else "Sync failed",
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
            // Fallback to FETCH_HEAD comparison if symbolic upstream wasn't resolved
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
                summary = "Vault is already up to date with origin/$defaultBranch",
                toastMessage = "Already up to date",
                commitSha = localSha,
                commitTimestampMs = readHeadCommitTimestampMs(repoDir, customBinaryPath),
                pendingChangesCount = countPendingChanges(repoDir, customBinaryPath),
                rawOutput = transcript.toString(),
                durationMs = System.currentTimeMillis() - start,
            )
        }

        onPhaseChange?.invoke(SyncPhase.PULL)
        // Preserve dirty working tree edits safely if remote changed overlapping files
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

        val mergeRes = executor.run(
            repoDir,
            listOf("merge", "--no-edit", "FETCH_HEAD"),
            token,
            authorName,
            authorEmail,
            customBinaryPath,
        )
        transcript.appendLine(mergeRes.combinedOutput)

        val conflictFiles = mutableListOf<String>()
        if (!mergeRes.isSuccess) {
            conflictFiles += resolveMergeConflictsAutomatically(
                repoDir = repoDir,
                authorName = authorName,
                authorEmail = authorEmail,
                customBinaryPath = customBinaryPath,
                transcript = transcript,
            )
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
            "Vault synced (conflict copy saved)"
        } else {
            "Vault synced"
        }
        val summary = if (conflictFiles.isNotEmpty()) {
            "Pulled & auto-resolved ${conflictFiles.size} conflict(s)"
        } else {
            "Pulled latest updates from origin/$defaultBranch"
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
                    toastMessage = "Sync failed · Changes not pushed",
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
                    toastMessage = "Sync failed · Changes not pushed",
                    rawOutput = transcript.toString(),
                    durationMs = System.currentTimeMillis() - start,
                )
            }
        }

        val localSha = readHeadSha(repoDir, customBinaryPath)
        if (localSha.isEmpty()) {
            return GitSyncResult(
                outcome = SyncOutcome.ALREADY_UP_TO_DATE,
                summary = "No notes to push yet",
                toastMessage = "Already up to date · Nothing to push",
                rawOutput = transcript.toString(),
                durationMs = System.currentTimeMillis() - start,
            )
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
                        summary = "Vault is already up to date on GitHub",
                        toastMessage = "Already up to date · Nothing to push",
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
                        summary = "Pulled remote updates from origin/$defaultBranch",
                        toastMessage = if (conflictFiles.isNotEmpty()) {
                            "Vault synced (conflict copy saved)"
                        } else {
                            "Vault synced"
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
                    toastMessage = "Sync failed · Changes not pushed",
                    commitSha = localSha,
                    pendingChangesCount = countPendingChanges(repoDir, customBinaryPath),
                    rawOutput = transcript.toString(),
                    durationMs = System.currentTimeMillis() - start,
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
                toastMessage = "Sync failed · Changes not pushed",
                commitSha = readHeadSha(repoDir, customBinaryPath),
                commitTimestampMs = readHeadCommitTimestampMs(repoDir, customBinaryPath),
                pendingChangesCount = countPendingChanges(repoDir, customBinaryPath),
                rawOutput = transcript.toString(),
                durationMs = System.currentTimeMillis() - start,
            )
        }

        val finalOutcome = if (conflictFiles.isNotEmpty()) SyncOutcome.CONFLICT_RESOLVED else SyncOutcome.PUSHED
        val finalToast = if (conflictFiles.isNotEmpty()) {
            "Changes pushed (conflict copy saved)"
        } else {
            "Vault synced · Changes pushed"
        }
        val finalSummary = if (conflictFiles.isNotEmpty()) {
            "Pushed with ${conflictFiles.size} auto-resolved conflict copy"
        } else {
            "Committed and pushed changes to origin/$defaultBranch"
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
        val unmergedRes = executor.run(
            repoDir,
            listOf("diff", "--name-only", "--diff-filter=U"),
            customBinaryPath = customBinaryPath,
        )
        val conflictedPaths = unmergedRes.stdout.lines().map { it.trim() }.filter { it.isNotEmpty() }
        if (conflictedPaths.isEmpty()) return emptyList()

        val remoteStage = if (isStashPopConflict) ":2" else ":3"
        val keepLocalFlag = if (isStashPopConflict) "--theirs" else "--ours"
        val fallbackFlag = if (isStashPopConflict) "--ours" else "--theirs"

        val stamp = SimpleDateFormat("yyyyMMdd-HHmmss", Locale.US).format(Date())
        val createdCopies = mutableListOf<String>()

        for (relPath in conflictedPaths) {
            val remoteShow = executor.run(
                repoDir,
                listOf("show", "$remoteStage:$relPath"),
                customBinaryPath = customBinaryPath,
            )
            if (remoteShow.isSuccess) {
                val conflictRelPath = buildConflictCopyPath(relPath, stamp)
                val destFile = File(repoDir, conflictRelPath)
                destFile.parentFile?.mkdirs()
                destFile.writeText(remoteShow.stdout)
                createdCopies.add(conflictRelPath)
                transcript.appendLine("[conflict] Saved incoming remote version to $conflictRelPath")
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
        }

        if (createdCopies.isNotEmpty()) {
            executor.run(repoDir, listOf("add", "-A"), customBinaryPath = customBinaryPath)
        }

        if (commitResolution) {
            val commitRes = executor.run(
                repoDir,
                listOf("commit", "--no-edit", "-m", "obsync: auto-resolved conflict ($stamp)"),
                authorName = authorName,
                authorEmail = authorEmail,
                customBinaryPath = customBinaryPath,
            )
            transcript.appendLine(commitRes.combinedOutput)
        }

        return createdCopies
    }

    internal fun buildConflictCopyPath(originalRelPath: String, stamp: String): String {
        val file = File(originalRelPath)
        val parent = file.parent
        val name = file.name
        val dotIdx = name.lastIndexOf('.')
        val conflictName = if (dotIdx > 0) {
            "${name.substring(0, dotIdx)}.sync-conflict-$stamp.${name.substring(dotIdx + 1)}"
        } else {
            "$name.sync-conflict-$stamp"
        }
        return if (parent.isNullOrBlank()) conflictName else "$parent/$conflictName"
    }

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
        return (fatal ?: lines.lastOrNull() ?: "Git exit code ${res.exitCode}").take(140)
    }

    private companion object {
        val PROGRESS_PERCENT_REGEX = Regex("""(\d{1,3})%""")
    }
}

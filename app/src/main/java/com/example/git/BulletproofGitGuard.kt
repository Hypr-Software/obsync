package com.example.git

import java.io.File

class BulletproofGitGuard(
    private val executor: NativeGitExecutor,
) {
    /**
     * Enforces single-remote (`origin`) and default-branch (`defaultBranch`) invariants,
     * repairs stale locks, aborts incomplete merges/rebases, and recovers from detached HEAD
     * without losing uncommitted Obsidian notes.
     */
    suspend fun prepareRepo(
        repoDir: File,
        cloneUrl: String,
        defaultBranch: String,
        token: String,
        authorName: String,
        authorEmail: String,
        customBinaryPath: String,
        transcript: StringBuilder,
    ): Boolean {
        val gitDir = File(repoDir, ".git")
        if (!gitDir.exists() || !gitDir.isDirectory) {
            transcript.appendLine("Error: .git directory missing at ${repoDir.absolutePath}")
            return false
        }

        // 1. Clean stale index.lock (safe because caller holds the per-vault Mutex)
        val indexLock = File(gitDir, "index.lock")
        if (indexLock.exists()) {
            indexLock.delete()
            transcript.appendLine("[guard] Removed stale .git/index.lock")
        }

        // 2. Abort any leftover interrupted merge / rebase / cherry-pick state
        if (File(gitDir, "MERGE_HEAD").exists()) {
            val res = executor.run(repoDir, listOf("merge", "--abort"), token, authorName, authorEmail, customBinaryPath)
            transcript.appendLine(res.combinedOutput)
            File(gitDir, "MERGE_HEAD").delete()
            File(gitDir, "MERGE_MSG").delete()
        }
        if (File(gitDir, "rebase-merge").exists() || File(gitDir, "rebase-apply").exists()) {
            val res = executor.run(repoDir, listOf("rebase", "--abort"), token, authorName, authorEmail, customBinaryPath)
            transcript.appendLine(res.combinedOutput)
            File(gitDir, "rebase-merge").deleteRecursively()
            File(gitDir, "rebase-apply").deleteRecursively()
        }
        if (File(gitDir, "CHERRY_PICK_HEAD").exists()) {
            val res = executor.run(repoDir, listOf("cherry-pick", "--abort"), token, authorName, authorEmail, customBinaryPath)
            transcript.appendLine(res.combinedOutput)
            File(gitDir, "CHERRY_PICK_HEAD").delete()
        }

        // 3. Enforce single `origin` remote pointing to cloneUrl
        val remoteUrlRes = executor.run(
            repoDir,
            listOf("remote", "get-url", "origin"),
            token,
            authorName,
            authorEmail,
            customBinaryPath,
        )
        if (!remoteUrlRes.isSuccess) {
            val addRes = executor.run(
                repoDir,
                listOf("remote", "add", "origin", cloneUrl),
                token,
                authorName,
                authorEmail,
                customBinaryPath,
            )
            transcript.appendLine(addRes.combinedOutput)
        } else if (remoteUrlRes.stdout.trim() != cloneUrl) {
            val setRes = executor.run(
                repoDir,
                listOf("remote", "set-url", "origin", cloneUrl),
                token,
                authorName,
                authorEmail,
                customBinaryPath,
            )
            transcript.appendLine(setRes.combinedOutput)
        }

        // 4. Persist safe mobile config inside the repo
        executor.run(repoDir, listOf("config", "core.fileMode", "false"), customBinaryPath = customBinaryPath)
        executor.run(repoDir, listOf("config", "pull.rebase", "false"), customBinaryPath = customBinaryPath)
        executor.run(repoDir, listOf("config", "branch.$defaultBranch.remote", "origin"), customBinaryPath = customBinaryPath)
        executor.run(
            repoDir,
            listOf("config", "branch.$defaultBranch.merge", "refs/heads/$defaultBranch"),
            customBinaryPath = customBinaryPath,
        )

        // 5. Prevent detached HEAD or wrong branch drift
        val headSym = executor.run(
            repoDir,
            listOf("symbolic-ref", "--short", "-q", "HEAD"),
            customBinaryPath = customBinaryPath,
        )
        val currentBranch = if (headSym.isSuccess) headSym.stdout.trim() else null
        if (currentBranch != defaultBranch) {
            transcript.appendLine("[guard] Recovering HEAD (${currentBranch ?: "DETACHED"}) -> $defaultBranch")
            val headExists = executor.run(
                repoDir,
                listOf("rev-parse", "--verify", "HEAD"),
                customBinaryPath = customBinaryPath,
            ).isSuccess

            if (!headExists) {
                val symFix = executor.run(
                    repoDir,
                    listOf("symbolic-ref", "HEAD", "refs/heads/$defaultBranch"),
                    customBinaryPath = customBinaryPath,
                )
                transcript.appendLine(symFix.combinedOutput)
                return symFix.isSuccess
            }

            val status = executor.run(
                repoDir,
                listOf("status", "--porcelain"),
                customBinaryPath = customBinaryPath,
            )
            val hadDirtyFiles = status.stdout.isNotBlank()
            if (hadDirtyFiles) {
                val stashRes = executor.run(
                    repoDir,
                    listOf("stash", "push", "-u", "-m", "obsync-head-recovery"),
                    customBinaryPath = customBinaryPath,
                )
                transcript.appendLine(stashRes.combinedOutput)
            }

            val defaultBranchExists = executor.run(
                repoDir,
                listOf("show-ref", "--verify", "--quiet", "refs/heads/$defaultBranch"),
                customBinaryPath = customBinaryPath,
            ).isSuccess

            val checkoutRes = if (defaultBranchExists) {
                executor.run(repoDir, listOf("checkout", defaultBranch), customBinaryPath = customBinaryPath)
            } else {
                executor.run(repoDir, listOf("checkout", "-B", defaultBranch), customBinaryPath = customBinaryPath)
            }
            transcript.appendLine(checkoutRes.combinedOutput)

            if (hadDirtyFiles) {
                val popRes = executor.run(
                    repoDir,
                    listOf("stash", "pop"),
                    customBinaryPath = customBinaryPath,
                )
                transcript.appendLine(popRes.combinedOutput)
            }
            return checkoutRes.isSuccess
        }

        return true
    }
}

package com.hypr.obsync.git

import android.content.Context
import android.system.Os
import com.hypr.obsync.R
import java.io.File
import java.util.concurrent.TimeUnit

data class GitBinaryDiagnostic(
    val isAvailable: Boolean,
    val binaryPath: String,
    val versionOutput: String,
    val isCustomBinary: Boolean,
    val errorMessage: String = "",
)

class GitBinaryManager(private val context: Context) {

    private val gitRootDir = File(context.filesDir, "obsync_git")
    private val execDir = File(gitRootDir, "exec")
    private val homeDir = File(gitRootDir, "home")
    private val caCertFile = File(gitRootDir, "cacert.pem")

    @Synchronized
    fun ensureEnvironmentReady(): GitBinaryEnvironment {
        gitRootDir.mkdirs()
        execDir.mkdirs()
        homeDir.mkdirs()

        ensureCaCertificates()
        ensureGitConfigHome()
        ensureExecSymlinks()

        return GitBinaryEnvironment(
            nativeLibDir = context.applicationInfo.nativeLibraryDir.orEmpty(),
            execDir = execDir.absolutePath,
            homeDir = homeDir.absolutePath,
            caCertPath = caCertFile.absolutePath,
        )
    }

    fun resolveGitExecutable(customBinaryPath: String): String {
        val custom = customBinaryPath.trim()
        if (custom.isNotEmpty()) {
            return custom
        }
        val nativeDir = context.applicationInfo.nativeLibraryDir.orEmpty()
        return if (nativeDir.isNotBlank()) {
            File(nativeDir, "libgit.so").absolutePath
        } else {
            "libgit.so"
        }
    }

    fun probeVersion(customBinaryPath: String = ""): GitBinaryDiagnostic {
        val env = ensureEnvironmentReady()
        val custom = customBinaryPath.trim()
        val gitPath = resolveGitExecutable(custom)
        val gitFile = File(gitPath)

        if (!gitFile.exists()) {
            return GitBinaryDiagnostic(
                isAvailable = false,
                binaryPath = gitPath,
                versionOutput = "",
                isCustomBinary = custom.isNotEmpty(),
                errorMessage = context.getString(R.string.git_binary_not_found, gitPath),
            )
        }

        if (!gitFile.canExecute()) {
            runCatching { gitFile.setExecutable(true, true) }
        }

        return runCatching {
            val pb = ProcessBuilder(gitPath, "--version")
            val procEnv = pb.environment()
            procEnv["LD_LIBRARY_PATH"] = buildLdLibraryPath(env.nativeLibDir, gitFile.parent)
            procEnv["GIT_EXEC_PATH"] = env.execDir
            procEnv["HOME"] = env.homeDir
            pb.redirectErrorStream(true)

            val process = pb.start()
            val output = process.inputStream.bufferedReader().readText().trim()
            val finished = process.waitForCompat(10, TimeUnit.SECONDS)
            if (!finished) {
                process.destroyForciblyCompat()
                return@runCatching GitBinaryDiagnostic(
                    isAvailable = false,
                    binaryPath = gitPath,
                    versionOutput = "",
                    isCustomBinary = custom.isNotEmpty(),
                    errorMessage = context.getString(R.string.git_binary_probe_timeout),
                )
            }
            val code = process.exitValue()
            val remoteHttpsLink = File(env.execDir, "git-remote-https")
            val remoteHttpsReady = remoteHttpsLink.exists() && remoteHttpsLink.canExecute()
            if (code == 0 && output.contains("git", ignoreCase = true) && remoteHttpsReady) {
                GitBinaryDiagnostic(
                    isAvailable = true,
                    binaryPath = gitPath,
                    versionOutput = output,
                    isCustomBinary = custom.isNotEmpty(),
                )
            } else if (code == 0 && !remoteHttpsReady) {
                GitBinaryDiagnostic(
                    isAvailable = false,
                    binaryPath = gitPath,
                    versionOutput = output,
                    isCustomBinary = custom.isNotEmpty(),
                    errorMessage = context.getString(R.string.git_binary_helper_missing, remoteHttpsLink.absolutePath),
                )
            } else {
                GitBinaryDiagnostic(
                    isAvailable = false,
                    binaryPath = gitPath,
                    versionOutput = output,
                    isCustomBinary = custom.isNotEmpty(),
                    errorMessage = output.ifBlank { context.getString(R.string.git_binary_exit_code, code) },
                )
            }
        }.getOrElse { err ->
            GitBinaryDiagnostic(
                isAvailable = false,
                binaryPath = gitPath,
                versionOutput = "",
                isCustomBinary = custom.isNotEmpty(),
                errorMessage = err.localizedMessage ?: context.getString(R.string.git_binary_exec_failed),
            )
        }
    }

    fun buildLdLibraryPath(nativeLibDir: String, customParentDir: String? = null): String {
        val parts = linkedSetOf<String>()
        if (!customParentDir.isNullOrBlank() && customParentDir != nativeLibDir) {
            parts.add(customParentDir)
        }
        parts.add(nativeLibDir)
        return parts.joinToString(":")
    }

    private fun ensureCaCertificates() {
        runCatching {
            context.assets.open("cacert.pem").use { input ->
                val bytes = input.readBytes()
                if (!caCertFile.exists() || caCertFile.length() != bytes.size.toLong()) {
                    caCertFile.writeBytes(bytes)
                }
            }
        }
    }

    private fun ensureGitConfigHome() {
        val gitConfig = File(homeDir, ".gitconfig")
        if (!gitConfig.exists()) {
            gitConfig.writeText(
                """
                [safe]
                    directory = *
                [core]
                    fileMode = false
                    autocrlf = false
                [pull]
                    rebase = false
                """.trimIndent() + "\n",
            )
        }
    }

    private fun ensureExecSymlinks() {
        val nativeDir = context.applicationInfo.nativeLibraryDir?.takeIf { it.isNotBlank() } ?: return
        val libGit = File(nativeDir, "libgit.so").absolutePath
        val libRemoteHttp = File(nativeDir, "libgit_remote_http.so").absolutePath
        val libHttpFetch = File(nativeDir, "libgit_http_fetch.so").absolutePath
        val libHttpPush = File(nativeDir, "libgit_http_push.so").absolutePath

        val symlinkTargets = linkedMapOf(
            "git" to libGit,
            "git-remote-https" to libRemoteHttp,
            "git-remote-http" to libRemoteHttp,
            "git-http-fetch" to libHttpFetch,
            "git-http-push" to libHttpPush,
        )

        val builtinHelpers = listOf(
            "git-add", "git-branch", "git-cat-file", "git-checkout", "git-clean",
            "git-clone", "git-commit", "git-config", "git-diff", "git-fetch",
            "git-fetch-pack", "git-index-pack", "git-init", "git-log", "git-ls-files",
            "git-ls-remote", "git-merge", "git-merge-base", "git-merge-file",
            "git-merge-index", "git-merge-ort", "git-merge-ours", "git-merge-recursive",
            "git-mv", "git-pack-objects", "git-prune", "git-pull", "git-push",
            "git-rebase", "git-receive-pack", "git-remote", "git-reset", "git-rev-list",
            "git-rev-parse", "git-rm", "git-show", "git-stash", "git-status",
            "git-symbolic-ref", "git-unpack-objects", "git-update-index", "git-upload-pack",
        )
        builtinHelpers.forEach { helper -> symlinkTargets[helper] = libGit }

        symlinkTargets.forEach { (name, target) ->
            val targetFile = File(target)
            if (!targetFile.exists()) return@forEach
            if (!targetFile.canExecute()) {
                runCatching { targetFile.setExecutable(true, false) }
            }
            val linkFile = File(execDir, name)
            runCatching {
                val existingTarget = runCatching { Os.readlink(linkFile.absolutePath) }.getOrNull()
                if (existingTarget == target && linkFile.exists()) {
                    return@forEach
                }
                val entryExists = runCatching { Os.lstat(linkFile.absolutePath) }.isSuccess
                if (entryExists || linkFile.exists()) {
                    runCatching { Os.remove(linkFile.absolutePath) }
                    if (runCatching { Os.lstat(linkFile.absolutePath) }.isSuccess) {
                        linkFile.delete()
                    }
                }
                Os.symlink(target, linkFile.absolutePath)
            }
        }
    }
}

data class GitBinaryEnvironment(
    val nativeLibDir: String,
    val execDir: String,
    val homeDir: String,
    val caCertPath: String,
)

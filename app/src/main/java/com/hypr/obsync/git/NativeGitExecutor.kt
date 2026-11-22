package com.hypr.obsync.git

import android.content.Context
import android.util.Base64
import com.hypr.obsync.R
import com.hypr.obsync.telemetry.TelemetryClient
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.util.concurrent.TimeUnit

data class GitCommandResult(
    val exitCode: Int,
    val stdout: String,
    val stderr: String,
    val commandDisplay: String,
) {
    val isSuccess: Boolean get() = exitCode == 0
    val combinedOutput: String
        get() = buildString {
            append("$ ").append(commandDisplay).append('\n')
            if (stdout.isNotBlank()) append(stdout.trimEnd()).append('\n')
            if (stderr.isNotBlank()) append(stderr.trimEnd()).append('\n')
        }.trimEnd()
}

interface NativeGitExecutor {
    suspend fun run(
        workingDir: File?,
        args: List<String>,
        token: String = "",
        authorName: String = "Obsync",
        authorEmail: String = "obsync@users.noreply.github.com",
        customBinaryPath: String = "",
        timeoutSeconds: Long = 120L,
        onStderrProgress: ((String) -> Unit)? = null,
    ): GitCommandResult
}

class ProcessNativeGitExecutor(
    private val context: Context,
    private val binaryManager: GitBinaryManager,
    private val telemetryClient: TelemetryClient? = null,
) : NativeGitExecutor {
    override suspend fun run(
        workingDir: File?,
        args: List<String>,
        token: String,
        authorName: String,
        authorEmail: String,
        customBinaryPath: String,
        timeoutSeconds: Long,
        onStderrProgress: ((String) -> Unit)?,
    ): GitCommandResult = withContext(Dispatchers.IO) {
        val envInfo = binaryManager.ensureEnvironmentReady()
        val gitBinary = binaryManager.resolveGitExecutable(customBinaryPath)
        val gitFile = File(gitBinary)
        val command = listOf(gitBinary) + args
        val displayCmd = "git " + args.joinToString(" ")

        if (!gitFile.exists()) {
            telemetryClient?.recordError(
                eventType = "git_process_error",
                message = "Native git binary missing",
                context = mapOf(
                    "git_subcommand" to args.firstOrNull().orEmpty(),
                    "exit_code" to 127,
                ),
                explicitSecrets = listOfNotNull(token.takeIf { it.isNotBlank() }),
            )
            return@withContext GitCommandResult(
                exitCode = 127,
                stdout = "",
                stderr = context.getString(R.string.git_stderr_binary_missing, gitBinary),
                commandDisplay = displayCmd,
            )
        }

        runCatching {
            val pb = ProcessBuilder(command)
            if (workingDir != null && workingDir.exists()) {
                pb.directory(workingDir)
            }

            val procEnv = pb.environment()
            procEnv["LD_LIBRARY_PATH"] = binaryManager.buildLdLibraryPath(
                nativeLibDir = envInfo.nativeLibDir,
                customParentDir = if (customBinaryPath.isNotBlank()) gitFile.parent else null,
            )
            procEnv["GIT_EXEC_PATH"] = envInfo.execDir
            val existingPath = System.getenv("PATH").orEmpty()
            procEnv["PATH"] = listOfNotNull(
                envInfo.execDir.takeIf { it.isNotBlank() },
                envInfo.nativeLibDir.takeIf { it.isNotBlank() },
                existingPath.takeIf { it.isNotBlank() },
            ).joinToString(":")
            procEnv["GIT_SSL_CAINFO"] = envInfo.caCertPath
            procEnv["CURL_CA_BUNDLE"] = envInfo.caCertPath
            procEnv["SSL_CERT_FILE"] = envInfo.caCertPath
            procEnv["HOME"] = envInfo.homeDir
            procEnv["GIT_TERMINAL_PROMPT"] = "0"
            procEnv["GIT_CONFIG_NOSYSTEM"] = "1"
            procEnv["LC_ALL"] = "C.UTF-8"

            val configEntries = mutableListOf(
                "safe.directory" to "*",
                "core.fileMode" to "false",
                "core.autocrlf" to "false",
                "pull.rebase" to "false",
                "merge.conflictStyle" to "merge",
                "user.name" to authorName.ifBlank { "Obsync" },
                "user.email" to authorEmail.ifBlank { "obsync@users.noreply.github.com" },
            )
            if (token.isNotBlank()) {
                val basicCred = Base64.encodeToString(
                    "x-access-token:$token".toByteArray(Charsets.UTF_8),
                    Base64.NO_WRAP,
                )
                configEntries.add("http.https://github.com/.extraheader" to "Authorization: Basic $basicCred")
            }

            procEnv["GIT_CONFIG_COUNT"] = configEntries.size.toString()
            configEntries.forEachIndexed { index, (k, v) ->
                procEnv["GIT_CONFIG_KEY_$index"] = k
                procEnv["GIT_CONFIG_VALUE_$index"] = v
            }

            val process = pb.start()
            var stdoutText = ""
            var stderrText = ""

            val outThread = Thread {
                stdoutText = runCatching {
                    process.inputStream.bufferedReader().readText()
                }.getOrDefault("")
            }
            val errThread = Thread {
                stderrText = runCatching {
                    if (onStderrProgress == null) {
                        process.errorStream.bufferedReader().readText()
                    } else {
                        val fullBuffer = StringBuilder()
                        val lineBuffer = StringBuilder()
                        val reader = process.errorStream.bufferedReader()
                        var chInt = reader.read()
                        while (chInt != -1) {
                            val ch = chInt.toChar()
                            if (ch == '\r' || ch == '\n') {
                                if (lineBuffer.isNotEmpty()) {
                                    val segment = sanitizeOutput(lineBuffer.toString().trim(), token)
                                    if (segment.isNotEmpty()) {
                                        onStderrProgress(segment)
                                    }
                                    lineBuffer.setLength(0)
                                }
                                fullBuffer.append('\n')
                            } else {
                                lineBuffer.append(ch)
                                fullBuffer.append(ch)
                            }
                            chInt = reader.read()
                        }
                        if (lineBuffer.isNotEmpty()) {
                            val segment = sanitizeOutput(lineBuffer.toString().trim(), token)
                            if (segment.isNotEmpty()) {
                                onStderrProgress(segment)
                            }
                        }
                        fullBuffer.toString()
                    }
                }.getOrDefault("")
            }
            outThread.start()
            errThread.start()

            val completed = process.waitForCompat(timeoutSeconds, TimeUnit.SECONDS)
            if (!completed) {
                process.destroyForciblyCompat()
                outThread.join(1000)
                errThread.join(1000)
                telemetryClient?.recordError(
                    eventType = "git_process_error",
                    message = "Git command timed out after ${timeoutSeconds}s",
                    context = mapOf(
                        "git_subcommand" to args.firstOrNull().orEmpty(),
                        "exit_code" to 124,
                        "timeout_seconds" to timeoutSeconds,
                    ),
                    explicitSecrets = listOfNotNull(token.takeIf { it.isNotBlank() }),
                )
                return@withContext GitCommandResult(
                    exitCode = 124,
                    stdout = sanitizeOutput(stdoutText, token),
                    stderr = context.getString(
                        R.string.git_stderr_timeout,
                        timeoutSeconds,
                        sanitizeOutput(stderrText, token),
                    ).trim(),
                    commandDisplay = displayCmd,
                )
            }

            outThread.join(2000)
            errThread.join(2000)

            GitCommandResult(
                exitCode = process.exitValue(),
                stdout = sanitizeOutput(stdoutText, token),
                stderr = sanitizeOutput(stderrText, token),
                commandDisplay = displayCmd,
            )
        }.getOrElse { err ->
            telemetryClient?.recordError(
                eventType = "git_process_error",
                message = err.localizedMessage ?: "Failed executing native git process.",
                throwable = err,
                context = mapOf(
                    "git_subcommand" to args.firstOrNull().orEmpty(),
                    "exit_code" to 1,
                ),
                explicitSecrets = listOfNotNull(token.takeIf { it.isNotBlank() }),
            )
            GitCommandResult(
                exitCode = 1,
                stdout = "",
                stderr = err.localizedMessage ?: context.getString(R.string.git_stderr_exec_failed),
                commandDisplay = displayCmd,
            )
        }
    }

    private fun sanitizeOutput(text: String, token: String): String {
        var clean = text
        if (token.isNotBlank()) {
            clean = clean.replace(token, "***")
        }
        return clean
    }
}

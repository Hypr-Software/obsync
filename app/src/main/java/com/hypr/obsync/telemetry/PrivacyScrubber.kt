package com.hypr.obsync.telemetry

object PrivacyScrubber {

    private val GITHUB_TOKEN_REGEX = Regex(
        """\b(?:ghp|gho|ghu|ghs|ghr)_[A-Za-z0-9_]{10,}|\bgithub_pat_[A-Za-z0-9_]{10,}""",
    )
    private val AUTH_HEADER_REGEX = Regex(
        """(?i)(Authorization\s*:\s*(?:Bearer|Basic)\s+)[^\s"']+""",
    )
    private val GIT_BASIC_URL_CRED_REGEX = Regex(
        """(https?://)[^@\s/]+:[^@\s/]+@""",
    )
    private val EMAIL_REGEX = Regex(
        """\b[A-Za-z0-9._%+-]+@[A-Za-z0-9.-]+\.[A-Za-z]{2,}\b""",
    )
    private val EXTERNAL_STORAGE_PATH_REGEX = Regex(
        """(?:/storage/emulated/\d+|/storage/[0-9A-Fa-f]{4}-[0-9A-Fa-f]{4}|/sdcard|/mnt/sdcard)[^\s"']*""",
    )
    private val APP_INTERNAL_PATH_REGEX = Regex(
        """/data/(?:user/\d+|data)/[A-Za-z0-9_.]+/files[^\s"']*""",
    )

    /**
     * Secrets registered at runtime (e.g. the decrypted GitHub token in flight) are redacted
     * from every scrub even when a call site forgets to pass them as [extraSecrets]. Cleared on
     * sign-out.
     */
    @Volatile
    private var registeredSecrets: List<String> = emptyList()

    fun registerSecret(secret: String) {
        val trimmed = secret.trim()
        if (trimmed.length >= 6) {
            registeredSecrets = (registeredSecrets + trimmed).distinct()
        }
    }

    fun clearSecrets() {
        registeredSecrets = emptyList()
    }

    fun scrub(
        input: String,
        extraSecrets: List<String> = emptyList(),
        maxLength: Int = 1_500,
    ): String {
        if (input.isBlank()) return ""
        var clean = input
        for (secret in (extraSecrets + registeredSecrets)) {
            if (secret.length >= 6) {
                clean = clean.replace(secret, "[REDACTED_SECRET]")
            }
        }
        clean = AUTH_HEADER_REGEX.replace(clean) { "${it.groupValues[1]}[REDACTED]" }
        clean = GIT_BASIC_URL_CRED_REGEX.replace(clean) { "${it.groupValues[1]}[REDACTED]@" }
        clean = GITHUB_TOKEN_REGEX.replace(clean, "[REDACTED_GH_TOKEN]")
        clean = EMAIL_REGEX.replace(clean, "[REDACTED_EMAIL]")
        clean = EXTERNAL_STORAGE_PATH_REGEX.replace(clean, "<vault_path>")
        clean = APP_INTERNAL_PATH_REGEX.replace(clean, "<app_files>")

        return if (clean.length > maxLength) {
            clean.take(maxLength - 3) + "..."
        } else {
            clean
        }
    }

    fun scrubContext(
        context: Map<String, Any?>,
        extraSecrets: List<String> = emptyList(),
    ): Map<String, Any?> {
        if (context.isEmpty()) return emptyMap()
        val sanitized = LinkedHashMap<String, Any?>(context.size)
        for ((key, value) in context) {
            sanitized[key] = when (value) {
                null -> null
                is String -> scrub(value, extraSecrets = extraSecrets, maxLength = 500)
                is Number, is Boolean -> value
                else -> scrub(value.toString(), extraSecrets = extraSecrets, maxLength = 500)
            }
        }
        return sanitized
    }
}

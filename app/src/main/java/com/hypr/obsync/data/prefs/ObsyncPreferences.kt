package com.hypr.obsync.data.prefs

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.hypr.obsync.telemetry.PrivacyScrubber
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import java.util.UUID

private val Context.obsyncDataStore: DataStore<Preferences> by preferencesDataStore(name = "obsync_settings")

enum class AuthMethod {
    NONE,
    OAUTH,
    PAT,
}

enum class TimingPreset {
    ECO,
    BALANCED,
    INSTANT,
}

enum class ThemeMode {
    SYSTEM,
    LIGHT,
    DARK,
}

data class ObsyncSettings(
    val accessToken: String = "",
    val authMethod: AuthMethod = AuthMethod.NONE,
    val tokenExpiresAt: Long = 0L,
    val githubUsername: String = "",
    val githubDisplayName: String = "",
    val githubEmail: String = "",
    val githubAvatarUrl: String = "",
    val githubAppSlug: String = "",
    val installationManageUrl: String = "",
    val masterEnabled: Boolean = false,
    val watcherEnabled: Boolean = true,
    val obsidianPackageName: String = "md.obsidian",
    val commitMessageTemplate: String = "vault sync: {timestamp} ({device})",
    val customGitBinaryPath: String = "",
    val remoteCommitEtag: String = "",
    val etagBoundCommitSha: String = "",
    val lastRemoteCheckTimestamp: Long = 0L,
    val lastPrefetchSha: String = "",
    val lastPrefetchTimestamp: Long = 0L,
    val timingPreset: TimingPreset = TimingPreset.BALANCED,
    val lastProcessKillCount: Int = 0,
    val lastProcessKillReason: String = "",
    val lastProcessKillTimestamp: Long = 0L,
    val onboardingCompleted: Boolean = false,
    val onboardingInProgress: Boolean = false,
    val soundEffectsEnabled: Boolean = true,
    val hapticsEnabled: Boolean = true,
    val authExpired: Boolean = false,
    val themeMode: ThemeMode = ThemeMode.DARK,
    val preferRebase: Boolean = true,
    val autoNormalizeLineEndings: Boolean = true,
) {
    val isSignedIn: Boolean get() = accessToken.isNotBlank() && githubUsername.isNotBlank()
    val authorName: String get() = githubDisplayName.ifBlank { githubUsername }
    val authorEmail: String get() = githubEmail.ifBlank { "$githubUsername@users.noreply.github.com" }
}

interface ObsyncPreferences {
    val settingsFlow: Flow<ObsyncSettings>

    suspend fun currentSettings(): ObsyncSettings

    suspend fun saveGitHubAuth(
        token: String,
        method: AuthMethod,
        username: String,
        displayName: String,
        email: String,
        avatarUrl: String,
        refreshToken: String = "",
        tokenExpiresAt: Long = 0L,
    ): Boolean

    suspend fun getRefreshToken(): String

    suspend fun saveGitHubInstallationMetadata(appSlug: String, manageUrl: String)

    suspend fun setAuthExpired(expired: Boolean)

    suspend fun clearGitHubAuth()

    suspend fun setMasterEnabled(enabled: Boolean)

    suspend fun setWatcherEnabled(enabled: Boolean)

    suspend fun updateRemoteCheck(etag: String?, timestamp: Long, boundCommitSha: String? = null)

    suspend fun updatePrefetchState(sha: String, timestamp: Long)

    suspend fun clearRemoteCheck()

    suspend fun setTimingPreset(preset: TimingPreset)

    suspend fun updateProcessKillInfo(count: Int, reason: String, timestamp: Long)

    suspend fun setOnboardingCompleted(completed: Boolean)

    suspend fun setOnboardingInProgress(inProgress: Boolean)

    suspend fun setSoundEffectsEnabled(enabled: Boolean)

    suspend fun setHapticsEnabled(enabled: Boolean)

    suspend fun setThemeMode(mode: ThemeMode)

    suspend fun setPreferRebase(enabled: Boolean)

    suspend fun setAutoNormalizeLineEndings(enabled: Boolean)

    suspend fun getOrCreateTelemetryInstallId(): String

    suspend fun savePendingOAuthState(state: String, createdAtMs: Long) {}

    suspend fun consumePendingOAuthState(): Pair<String, Long>? = null
}

class DataStoreObsyncPreferences(private val context: Context) : ObsyncPreferences {

    private object Keys {
        val ENCRYPTED_TOKEN = stringPreferencesKey("encrypted_token")
        val AUTH_METHOD = stringPreferencesKey("auth_method")
        val REFRESH_TOKEN = stringPreferencesKey("refresh_token")
        val TOKEN_EXPIRES_AT = longPreferencesKey("token_expires_at")
        val GITHUB_USERNAME = stringPreferencesKey("github_username")
        val GITHUB_DISPLAY_NAME = stringPreferencesKey("github_display_name")
        val GITHUB_EMAIL = stringPreferencesKey("github_email")
        val GITHUB_AVATAR_URL = stringPreferencesKey("github_avatar_url")
        val GITHUB_APP_SLUG = stringPreferencesKey("github_app_slug")
        val INSTALLATION_MANAGE_URL = stringPreferencesKey("installation_manage_url")
        val MASTER_ENABLED = booleanPreferencesKey("master_enabled")
        val WATCHER_ENABLED = booleanPreferencesKey("watcher_enabled")
        val OBSIDIAN_PACKAGE = stringPreferencesKey("obsidian_package")
        val COMMIT_TEMPLATE = stringPreferencesKey("commit_template")
        val CUSTOM_GIT_BINARY_PATH = stringPreferencesKey("custom_git_binary_path")
        val REMOTE_COMMIT_ETAG = stringPreferencesKey("remote_commit_etag")
        val ETAG_BOUND_COMMIT_SHA = stringPreferencesKey("etag_bound_commit_sha")
        val LAST_REMOTE_CHECK_TIMESTAMP = longPreferencesKey("last_remote_check_timestamp")
        val LAST_PREFETCH_SHA = stringPreferencesKey("last_prefetch_sha")
        val LAST_PREFETCH_TIMESTAMP = longPreferencesKey("last_prefetch_timestamp")
        val TIMING_PRESET = stringPreferencesKey("timing_preset")
        val LAST_PROCESS_KILL_COUNT = intPreferencesKey("last_process_kill_count")
        val LAST_PROCESS_KILL_REASON = stringPreferencesKey("last_process_kill_reason")
        val LAST_PROCESS_KILL_TIMESTAMP = longPreferencesKey("last_process_kill_timestamp")
        val ONBOARDING_COMPLETED = booleanPreferencesKey("onboarding_completed")
        val ONBOARDING_IN_PROGRESS = booleanPreferencesKey("onboarding_in_progress")
        val SOUND_EFFECTS_ENABLED = booleanPreferencesKey("sound_effects_enabled")
        val HAPTICS_ENABLED = booleanPreferencesKey("haptics_enabled")
        val AUTH_EXPIRED = booleanPreferencesKey("auth_expired")
        val TELEMETRY_INSTALL_ID = stringPreferencesKey("telemetry_install_id")
        val THEME_MODE = stringPreferencesKey("theme_mode")
        val PREFER_REBASE = booleanPreferencesKey("prefer_rebase")
        val AUTO_NORMALIZE_EOL = booleanPreferencesKey("auto_normalize_eol")
        val PENDING_OAUTH_STATE = stringPreferencesKey("pending_oauth_state")
        val PENDING_OAUTH_STATE_AT = longPreferencesKey("pending_oauth_state_at")
    }

    override val settingsFlow: Flow<ObsyncSettings> = context.obsyncDataStore.data.map { prefs ->
        val encrypted = prefs[Keys.ENCRYPTED_TOKEN].orEmpty()
        val authMethod = runCatching {
            AuthMethod.valueOf(prefs[Keys.AUTH_METHOD] ?: AuthMethod.NONE.name)
        }.getOrDefault(AuthMethod.NONE)
        val timingPreset = runCatching {
            TimingPreset.valueOf(prefs[Keys.TIMING_PRESET] ?: TimingPreset.BALANCED.name)
        }.getOrDefault(TimingPreset.BALANCED)

        ObsyncSettings(
            accessToken = CryptoHelper.decrypt(encrypted),
            authMethod = authMethod,
            tokenExpiresAt = prefs[Keys.TOKEN_EXPIRES_AT] ?: 0L,
            githubUsername = prefs[Keys.GITHUB_USERNAME].orEmpty(),
            githubDisplayName = prefs[Keys.GITHUB_DISPLAY_NAME].orEmpty(),
            githubEmail = prefs[Keys.GITHUB_EMAIL].orEmpty(),
            githubAvatarUrl = prefs[Keys.GITHUB_AVATAR_URL].orEmpty(),
            githubAppSlug = prefs[Keys.GITHUB_APP_SLUG].orEmpty(),
            installationManageUrl = prefs[Keys.INSTALLATION_MANAGE_URL].orEmpty(),
            masterEnabled = prefs[Keys.MASTER_ENABLED] ?: false,
            watcherEnabled = true,
            obsidianPackageName = prefs[Keys.OBSIDIAN_PACKAGE] ?: "md.obsidian",
            commitMessageTemplate = prefs[Keys.COMMIT_TEMPLATE]
                ?: "vault sync: {timestamp} ({device})",
            customGitBinaryPath = prefs[Keys.CUSTOM_GIT_BINARY_PATH].orEmpty(),
            remoteCommitEtag = prefs[Keys.REMOTE_COMMIT_ETAG].orEmpty(),
            etagBoundCommitSha = prefs[Keys.ETAG_BOUND_COMMIT_SHA].orEmpty(),
            lastRemoteCheckTimestamp = prefs[Keys.LAST_REMOTE_CHECK_TIMESTAMP] ?: 0L,
            lastPrefetchSha = prefs[Keys.LAST_PREFETCH_SHA].orEmpty(),
            lastPrefetchTimestamp = prefs[Keys.LAST_PREFETCH_TIMESTAMP] ?: 0L,
            timingPreset = timingPreset,
            lastProcessKillCount = prefs[Keys.LAST_PROCESS_KILL_COUNT] ?: 0,
            lastProcessKillReason = prefs[Keys.LAST_PROCESS_KILL_REASON].orEmpty(),
            lastProcessKillTimestamp = prefs[Keys.LAST_PROCESS_KILL_TIMESTAMP] ?: 0L,
            onboardingCompleted = prefs[Keys.ONBOARDING_COMPLETED] ?: false,
            onboardingInProgress = prefs[Keys.ONBOARDING_IN_PROGRESS] ?: false,
            soundEffectsEnabled = prefs[Keys.SOUND_EFFECTS_ENABLED] ?: true,
            hapticsEnabled = prefs[Keys.HAPTICS_ENABLED] ?: true,
            authExpired = prefs[Keys.AUTH_EXPIRED] ?: false,
            themeMode = runCatching {
                ThemeMode.valueOf(prefs[Keys.THEME_MODE] ?: ThemeMode.DARK.name)
            }.getOrDefault(ThemeMode.DARK),
            preferRebase = prefs[Keys.PREFER_REBASE] ?: true,
            autoNormalizeLineEndings = prefs[Keys.AUTO_NORMALIZE_EOL] ?: true,
        )
    }

    override suspend fun currentSettings(): ObsyncSettings = settingsFlow.first()

    override suspend fun saveGitHubAuth(
        token: String,
        method: AuthMethod,
        username: String,
        displayName: String,
        email: String,
        avatarUrl: String,
        refreshToken: String,
        tokenExpiresAt: Long,
    ): Boolean {
        val encrypted = CryptoHelper.encrypt(token) ?: return false
        val encryptedRefresh = refreshToken.takeIf { it.isNotBlank() }?.let {
            CryptoHelper.encrypt(it) ?: return false
        }.orEmpty()
        PrivacyScrubber.registerSecret(token)
        if (refreshToken.isNotBlank()) PrivacyScrubber.registerSecret(refreshToken)
        context.obsyncDataStore.edit { prefs ->
            prefs[Keys.ENCRYPTED_TOKEN] = encrypted
            prefs[Keys.AUTH_METHOD] = method.name
            prefs[Keys.GITHUB_USERNAME] = username
            prefs[Keys.GITHUB_DISPLAY_NAME] = displayName
            prefs[Keys.GITHUB_EMAIL] = email
            prefs[Keys.GITHUB_AVATAR_URL] = avatarUrl
            if (encryptedRefresh.isNotBlank()) {
                prefs[Keys.REFRESH_TOKEN] = encryptedRefresh
            } else {
                prefs.remove(Keys.REFRESH_TOKEN)
            }
            prefs[Keys.TOKEN_EXPIRES_AT] = tokenExpiresAt
            prefs[Keys.AUTH_EXPIRED] = false
        }
        return true
    }

    override suspend fun getRefreshToken(): String {
        val encrypted = context.obsyncDataStore.data.first()[Keys.REFRESH_TOKEN].orEmpty()
        return CryptoHelper.decrypt(encrypted)
    }

    override suspend fun saveGitHubInstallationMetadata(appSlug: String, manageUrl: String) {
        context.obsyncDataStore.edit { prefs ->
            if (appSlug.isNotBlank()) prefs[Keys.GITHUB_APP_SLUG] = appSlug.trim()
            if (manageUrl.isNotBlank()) prefs[Keys.INSTALLATION_MANAGE_URL] = manageUrl.trim()
        }
    }

    override suspend fun setAuthExpired(expired: Boolean) {
        context.obsyncDataStore.edit { prefs ->
            prefs[Keys.AUTH_EXPIRED] = expired
        }
    }

    override suspend fun clearGitHubAuth() {
        PrivacyScrubber.clearSecrets()
        context.obsyncDataStore.edit { prefs ->
            prefs.remove(Keys.ENCRYPTED_TOKEN)
            prefs[Keys.AUTH_METHOD] = AuthMethod.NONE.name
            prefs.remove(Keys.REFRESH_TOKEN)
            prefs.remove(Keys.TOKEN_EXPIRES_AT)
            prefs.remove(Keys.GITHUB_USERNAME)
            prefs.remove(Keys.GITHUB_DISPLAY_NAME)
            prefs.remove(Keys.GITHUB_EMAIL)
            prefs.remove(Keys.GITHUB_AVATAR_URL)
            prefs.remove(Keys.INSTALLATION_MANAGE_URL)
            prefs.remove(Keys.REMOTE_COMMIT_ETAG)
            prefs.remove(Keys.ETAG_BOUND_COMMIT_SHA)
            prefs.remove(Keys.LAST_REMOTE_CHECK_TIMESTAMP)
            prefs.remove(Keys.LAST_PREFETCH_SHA)
            prefs.remove(Keys.LAST_PREFETCH_TIMESTAMP)
            prefs[Keys.AUTH_EXPIRED] = false
        }
    }

    override suspend fun setMasterEnabled(enabled: Boolean) {
        context.obsyncDataStore.edit { it[Keys.MASTER_ENABLED] = enabled }
    }

    override suspend fun setWatcherEnabled(enabled: Boolean) {
        context.obsyncDataStore.edit { it[Keys.WATCHER_ENABLED] = enabled }
    }

    override suspend fun updateRemoteCheck(etag: String?, timestamp: Long, boundCommitSha: String?) {
        context.obsyncDataStore.edit { prefs ->
            if (!etag.isNullOrBlank()) {
                prefs[Keys.REMOTE_COMMIT_ETAG] = etag
                if (boundCommitSha != null) {
                    prefs[Keys.ETAG_BOUND_COMMIT_SHA] = boundCommitSha
                }
            } else if (boundCommitSha != null) {
                prefs[Keys.ETAG_BOUND_COMMIT_SHA] = boundCommitSha
            }
            prefs[Keys.LAST_REMOTE_CHECK_TIMESTAMP] = timestamp
        }
    }

    override suspend fun updatePrefetchState(sha: String, timestamp: Long) {
        context.obsyncDataStore.edit { prefs ->
            prefs[Keys.LAST_PREFETCH_SHA] = sha
            prefs[Keys.LAST_PREFETCH_TIMESTAMP] = timestamp
        }
    }

    override suspend fun clearRemoteCheck() {
        context.obsyncDataStore.edit { prefs ->
            prefs.remove(Keys.REMOTE_COMMIT_ETAG)
            prefs.remove(Keys.ETAG_BOUND_COMMIT_SHA)
            prefs.remove(Keys.LAST_REMOTE_CHECK_TIMESTAMP)
            prefs.remove(Keys.LAST_PREFETCH_SHA)
            prefs.remove(Keys.LAST_PREFETCH_TIMESTAMP)
        }
    }

    override suspend fun setTimingPreset(preset: TimingPreset) {
        context.obsyncDataStore.edit { prefs ->
            prefs[Keys.TIMING_PRESET] = preset.name
        }
    }

    override suspend fun updateProcessKillInfo(count: Int, reason: String, timestamp: Long) {
        context.obsyncDataStore.edit { prefs ->
            prefs[Keys.LAST_PROCESS_KILL_COUNT] = count
            prefs[Keys.LAST_PROCESS_KILL_REASON] = reason
            prefs[Keys.LAST_PROCESS_KILL_TIMESTAMP] = timestamp
        }
    }

    override suspend fun setOnboardingCompleted(completed: Boolean) {
        context.obsyncDataStore.edit { prefs ->
            prefs[Keys.ONBOARDING_COMPLETED] = completed
            if (completed) {
                prefs[Keys.ONBOARDING_IN_PROGRESS] = false
            }
        }
    }

    override suspend fun setOnboardingInProgress(inProgress: Boolean) {
        context.obsyncDataStore.edit { prefs ->
            prefs[Keys.ONBOARDING_IN_PROGRESS] = inProgress
        }
    }

    override suspend fun setSoundEffectsEnabled(enabled: Boolean) {
        context.obsyncDataStore.edit { prefs ->
            prefs[Keys.SOUND_EFFECTS_ENABLED] = enabled
        }
    }

    override suspend fun setHapticsEnabled(enabled: Boolean) {
        context.obsyncDataStore.edit { prefs ->
            prefs[Keys.HAPTICS_ENABLED] = enabled
        }
    }

    override suspend fun setThemeMode(mode: ThemeMode) {
        context.obsyncDataStore.edit { prefs ->
            prefs[Keys.THEME_MODE] = mode.name
        }
    }

    override suspend fun setPreferRebase(enabled: Boolean) {
        context.obsyncDataStore.edit { prefs ->
            prefs[Keys.PREFER_REBASE] = enabled
        }
    }

    override suspend fun setAutoNormalizeLineEndings(enabled: Boolean) {
        context.obsyncDataStore.edit { prefs ->
            prefs[Keys.AUTO_NORMALIZE_EOL] = enabled
        }
    }

    override suspend fun getOrCreateTelemetryInstallId(): String {
        val existing = context.obsyncDataStore.data.first()[Keys.TELEMETRY_INSTALL_ID]
        if (!existing.isNullOrBlank()) return existing
        val generated = UUID.randomUUID().toString()
        var resolved = generated
        context.obsyncDataStore.edit { prefs ->
            val current = prefs[Keys.TELEMETRY_INSTALL_ID]
            if (current.isNullOrBlank()) {
                prefs[Keys.TELEMETRY_INSTALL_ID] = generated
                resolved = generated
            } else {
                resolved = current
            }
        }
        return resolved
    }

    override suspend fun savePendingOAuthState(state: String, createdAtMs: Long) {
        context.obsyncDataStore.edit { prefs ->
            if (state.isBlank()) {
                prefs.remove(Keys.PENDING_OAUTH_STATE)
                prefs.remove(Keys.PENDING_OAUTH_STATE_AT)
            } else {
                prefs[Keys.PENDING_OAUTH_STATE] = state
                prefs[Keys.PENDING_OAUTH_STATE_AT] = createdAtMs
            }
        }
    }

    override suspend fun consumePendingOAuthState(): Pair<String, Long>? {
        var result: Pair<String, Long>? = null
        context.obsyncDataStore.edit { prefs ->
            val state = prefs[Keys.PENDING_OAUTH_STATE]
            val createdAt = prefs[Keys.PENDING_OAUTH_STATE_AT] ?: 0L
            prefs.remove(Keys.PENDING_OAUTH_STATE)
            prefs.remove(Keys.PENDING_OAUTH_STATE_AT)
            if (!state.isNullOrBlank() && createdAt > 0L) {
                result = state to createdAt
            }
        }
        return result
    }
}

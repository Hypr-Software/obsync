package com.example.data.prefs

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.example.telemetry.PrivacyScrubber
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import java.util.UUID

private val Context.obsyncDataStore: DataStore<Preferences> by preferencesDataStore(name = "obsync_settings")

enum class AuthMethod {
    NONE,
    FIREBASE_GITHUB,
    PAT,
}

data class ObsyncSettings(
    val accessToken: String = "",
    val authMethod: AuthMethod = AuthMethod.NONE,
    val firebaseUid: String = "",
    val githubUsername: String = "",
    val githubDisplayName: String = "",
    val githubEmail: String = "",
    val githubAvatarUrl: String = "",
    val githubAppSlug: String = "",
    val installationManageUrl: String = "",
    val masterEnabled: Boolean = false,
    val watcherEnabled: Boolean = true,
    val obsidianPackageName: String = "md.obsidian",
    val debounceSeconds: Int = 4,
    val commitMessageTemplate: String = "vault sync: {timestamp} ({device})",
    val periodicSyncEnabled: Boolean = false,
    val periodicIntervalMinutes: Long = 60L,
    val wifiOnly: Boolean = true,
    val requireBatteryNotLow: Boolean = true,
    val requireCharging: Boolean = false,
    val customGitBinaryPath: String = "",
    val pillToastEnabled: Boolean = true,
    val remoteCommitEtag: String = "",
    val lastRemoteCheckTimestamp: Long = 0L,
    val onboardingCompleted: Boolean = false,
    val onboardingInProgress: Boolean = false,
    val soundEffectsEnabled: Boolean = true,
    val hapticsEnabled: Boolean = true,
    val authExpired: Boolean = false,
) {
    val isSignedIn: Boolean get() = accessToken.isNotBlank() && githubUsername.isNotBlank()
}

class ObsyncPreferences(private val context: Context) {

    private object Keys {
        val ENCRYPTED_TOKEN = stringPreferencesKey("encrypted_token")
        val AUTH_METHOD = stringPreferencesKey("auth_method")
        val FIREBASE_UID = stringPreferencesKey("firebase_uid")
        val GITHUB_USERNAME = stringPreferencesKey("github_username")
        val GITHUB_DISPLAY_NAME = stringPreferencesKey("github_display_name")
        val GITHUB_EMAIL = stringPreferencesKey("github_email")
        val GITHUB_AVATAR_URL = stringPreferencesKey("github_avatar_url")
        val GITHUB_APP_SLUG = stringPreferencesKey("github_app_slug")
        val INSTALLATION_MANAGE_URL = stringPreferencesKey("installation_manage_url")
        val MASTER_ENABLED = booleanPreferencesKey("master_enabled")
        val WATCHER_ENABLED = booleanPreferencesKey("watcher_enabled")
        val OBSIDIAN_PACKAGE = stringPreferencesKey("obsidian_package")
        val DEBOUNCE_SECONDS = intPreferencesKey("debounce_seconds")
        val COMMIT_TEMPLATE = stringPreferencesKey("commit_template")
        val PERIODIC_SYNC_ENABLED = booleanPreferencesKey("periodic_sync_enabled")
        val PERIODIC_INTERVAL_MINUTES = longPreferencesKey("periodic_interval_minutes")
        val WIFI_ONLY = booleanPreferencesKey("wifi_only")
        val REQUIRE_BATTERY_NOT_LOW = booleanPreferencesKey("require_battery_not_low")
        val REQUIRE_CHARGING = booleanPreferencesKey("require_charging")
        val CUSTOM_GIT_BINARY_PATH = stringPreferencesKey("custom_git_binary_path")
        val REMOTE_COMMIT_ETAG = stringPreferencesKey("remote_commit_etag")
        val LAST_REMOTE_CHECK_TIMESTAMP = longPreferencesKey("last_remote_check_timestamp")
        val ONBOARDING_COMPLETED = booleanPreferencesKey("onboarding_completed")
        val ONBOARDING_IN_PROGRESS = booleanPreferencesKey("onboarding_in_progress")
        val SOUND_EFFECTS_ENABLED = booleanPreferencesKey("sound_effects_enabled")
        val HAPTICS_ENABLED = booleanPreferencesKey("haptics_enabled")
        val AUTH_EXPIRED = booleanPreferencesKey("auth_expired")
        val TELEMETRY_INSTALL_ID = stringPreferencesKey("telemetry_install_id")
    }

    val settingsFlow: Flow<ObsyncSettings> = context.obsyncDataStore.data.map { prefs ->
        val encrypted = prefs[Keys.ENCRYPTED_TOKEN].orEmpty()
        val authMethod = runCatching {
            AuthMethod.valueOf(prefs[Keys.AUTH_METHOD] ?: AuthMethod.NONE.name)
        }.getOrDefault(AuthMethod.NONE)

        ObsyncSettings(
            accessToken = CryptoHelper.decrypt(encrypted),
            authMethod = authMethod,
            firebaseUid = prefs[Keys.FIREBASE_UID].orEmpty(),
            githubUsername = prefs[Keys.GITHUB_USERNAME].orEmpty(),
            githubDisplayName = prefs[Keys.GITHUB_DISPLAY_NAME].orEmpty(),
            githubEmail = prefs[Keys.GITHUB_EMAIL].orEmpty(),
            githubAvatarUrl = prefs[Keys.GITHUB_AVATAR_URL].orEmpty(),
            githubAppSlug = prefs[Keys.GITHUB_APP_SLUG].orEmpty(),
            installationManageUrl = prefs[Keys.INSTALLATION_MANAGE_URL].orEmpty(),
            masterEnabled = prefs[Keys.MASTER_ENABLED] ?: false,
            watcherEnabled = prefs[Keys.WATCHER_ENABLED] ?: true,
            obsidianPackageName = prefs[Keys.OBSIDIAN_PACKAGE] ?: "md.obsidian",
            debounceSeconds = prefs[Keys.DEBOUNCE_SECONDS] ?: 4,
            commitMessageTemplate = prefs[Keys.COMMIT_TEMPLATE]
                ?: "vault sync: {timestamp} ({device})",
            periodicSyncEnabled = prefs[Keys.PERIODIC_SYNC_ENABLED] ?: false,
            periodicIntervalMinutes = prefs[Keys.PERIODIC_INTERVAL_MINUTES] ?: 60L,
            wifiOnly = prefs[Keys.WIFI_ONLY] ?: true,
            requireBatteryNotLow = prefs[Keys.REQUIRE_BATTERY_NOT_LOW] ?: true,
            requireCharging = prefs[Keys.REQUIRE_CHARGING] ?: false,
            customGitBinaryPath = prefs[Keys.CUSTOM_GIT_BINARY_PATH].orEmpty(),
            pillToastEnabled = true,
            remoteCommitEtag = prefs[Keys.REMOTE_COMMIT_ETAG].orEmpty(),
            lastRemoteCheckTimestamp = prefs[Keys.LAST_REMOTE_CHECK_TIMESTAMP] ?: 0L,
            onboardingCompleted = prefs[Keys.ONBOARDING_COMPLETED] ?: false,
            onboardingInProgress = prefs[Keys.ONBOARDING_IN_PROGRESS] ?: false,
            soundEffectsEnabled = prefs[Keys.SOUND_EFFECTS_ENABLED] ?: true,
            hapticsEnabled = prefs[Keys.HAPTICS_ENABLED] ?: true,
            authExpired = prefs[Keys.AUTH_EXPIRED] ?: false,
        )
    }

    suspend fun currentSettings(): ObsyncSettings = settingsFlow.first()

    suspend fun saveGitHubAuth(
        token: String,
        method: AuthMethod,
        firebaseUid: String,
        username: String,
        displayName: String,
        email: String,
        avatarUrl: String,
    ): Boolean {
        val encrypted = CryptoHelper.encrypt(token) ?: return false
        PrivacyScrubber.registerSecret(token)
        context.obsyncDataStore.edit { prefs ->
            prefs[Keys.ENCRYPTED_TOKEN] = encrypted
            prefs[Keys.AUTH_METHOD] = method.name
            prefs[Keys.FIREBASE_UID] = firebaseUid
            prefs[Keys.GITHUB_USERNAME] = username
            prefs[Keys.GITHUB_DISPLAY_NAME] = displayName
            prefs[Keys.GITHUB_EMAIL] = email
            prefs[Keys.GITHUB_AVATAR_URL] = avatarUrl
            prefs[Keys.AUTH_EXPIRED] = false
        }
        return true
    }

    suspend fun saveGitHubInstallationMetadata(appSlug: String, manageUrl: String) {
        context.obsyncDataStore.edit { prefs ->
            if (appSlug.isNotBlank()) prefs[Keys.GITHUB_APP_SLUG] = appSlug.trim()
            if (manageUrl.isNotBlank()) prefs[Keys.INSTALLATION_MANAGE_URL] = manageUrl.trim()
        }
    }

    suspend fun setAuthExpired(expired: Boolean) {
        context.obsyncDataStore.edit { prefs ->
            prefs[Keys.AUTH_EXPIRED] = expired
        }
    }

    suspend fun clearGitHubAuth() {
        PrivacyScrubber.clearSecrets()
        context.obsyncDataStore.edit { prefs ->
            prefs.remove(Keys.ENCRYPTED_TOKEN)
            prefs[Keys.AUTH_METHOD] = AuthMethod.NONE.name
            prefs.remove(Keys.FIREBASE_UID)
            prefs.remove(Keys.GITHUB_USERNAME)
            prefs.remove(Keys.GITHUB_DISPLAY_NAME)
            prefs.remove(Keys.GITHUB_EMAIL)
            prefs.remove(Keys.GITHUB_AVATAR_URL)
            prefs.remove(Keys.INSTALLATION_MANAGE_URL)
            prefs.remove(Keys.REMOTE_COMMIT_ETAG)
            prefs.remove(Keys.LAST_REMOTE_CHECK_TIMESTAMP)
            prefs[Keys.AUTH_EXPIRED] = false
        }
    }

    suspend fun setMasterEnabled(enabled: Boolean) {
        context.obsyncDataStore.edit { it[Keys.MASTER_ENABLED] = enabled }
    }

    suspend fun setWatcherEnabled(enabled: Boolean) {
        context.obsyncDataStore.edit { it[Keys.WATCHER_ENABLED] = enabled }
    }

    suspend fun setObsidianPackageName(packageName: String) {
        val clean = packageName.trim().ifBlank { "md.obsidian" }
        context.obsyncDataStore.edit { it[Keys.OBSIDIAN_PACKAGE] = clean }
    }

    suspend fun setDebounceSeconds(seconds: Int) {
        context.obsyncDataStore.edit { it[Keys.DEBOUNCE_SECONDS] = seconds.coerceIn(1, 30) }
    }

    suspend fun setCommitMessageTemplate(template: String) {
        val clean = template.trim().ifBlank { "vault sync: {timestamp} ({device})" }
        context.obsyncDataStore.edit { it[Keys.COMMIT_TEMPLATE] = clean }
    }

    suspend fun updatePeriodicSync(
        enabled: Boolean,
        intervalMinutes: Long,
        wifiOnly: Boolean,
        requireBatteryNotLow: Boolean,
        requireCharging: Boolean,
    ) {
        context.obsyncDataStore.edit { prefs ->
            prefs[Keys.PERIODIC_SYNC_ENABLED] = enabled
            prefs[Keys.PERIODIC_INTERVAL_MINUTES] = intervalMinutes.coerceAtLeast(15L)
            prefs[Keys.WIFI_ONLY] = wifiOnly
            prefs[Keys.REQUIRE_BATTERY_NOT_LOW] = requireBatteryNotLow
            prefs[Keys.REQUIRE_CHARGING] = requireCharging
        }
    }

    suspend fun setCustomGitBinaryPath(path: String) {
        context.obsyncDataStore.edit { it[Keys.CUSTOM_GIT_BINARY_PATH] = path.trim() }
    }

    suspend fun updateRemoteCheck(etag: String?, timestamp: Long) {
        context.obsyncDataStore.edit { prefs ->
            if (!etag.isNullOrBlank()) {
                prefs[Keys.REMOTE_COMMIT_ETAG] = etag
            }
            prefs[Keys.LAST_REMOTE_CHECK_TIMESTAMP] = timestamp
        }
    }

    suspend fun clearRemoteCheck() {
        context.obsyncDataStore.edit { prefs ->
            prefs.remove(Keys.REMOTE_COMMIT_ETAG)
            prefs.remove(Keys.LAST_REMOTE_CHECK_TIMESTAMP)
        }
    }

    suspend fun setOnboardingCompleted(completed: Boolean) {
        context.obsyncDataStore.edit { prefs ->
            prefs[Keys.ONBOARDING_COMPLETED] = completed
            if (completed) {
                prefs[Keys.ONBOARDING_IN_PROGRESS] = false
            }
        }
    }

    suspend fun setOnboardingInProgress(inProgress: Boolean) {
        context.obsyncDataStore.edit { prefs ->
            prefs[Keys.ONBOARDING_IN_PROGRESS] = inProgress
        }
    }

    suspend fun setSoundEffectsEnabled(enabled: Boolean) {
        context.obsyncDataStore.edit { prefs ->
            prefs[Keys.SOUND_EFFECTS_ENABLED] = enabled
        }
    }

    suspend fun setHapticsEnabled(enabled: Boolean) {
        context.obsyncDataStore.edit { prefs ->
            prefs[Keys.HAPTICS_ENABLED] = enabled
        }
    }

    suspend fun getOrCreateTelemetryInstallId(): String {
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
}

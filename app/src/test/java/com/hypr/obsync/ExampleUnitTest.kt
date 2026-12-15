package com.hypr.obsync

import com.hypr.obsync.data.github.GitHubOwnerDto
import com.hypr.obsync.data.github.GitHubRepoDto
import com.hypr.obsync.data.local.SyncLogEntity
import com.hypr.obsync.data.local.SyncOutcome
import com.hypr.obsync.data.local.SyncTrigger
import com.hypr.obsync.data.local.VaultEntity
import com.hypr.obsync.data.local.VaultSyncStatus
import com.hypr.obsync.data.prefs.AuthMethod
import com.hypr.obsync.data.prefs.ObsyncSettings
import com.hypr.obsync.git.SyncPhase
import com.hypr.obsync.ui.CloneDraftState
import com.hypr.obsync.ui.ObsyncUiState
import com.hypr.obsync.ui.SystemStatusState
import com.hypr.obsync.ui.components.AsciiStreamMode
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class ExampleUnitTest {

    @Test
    fun `clone draft resolves subfolder and avoids duplicate repo folder name`() {
        val repo = GitHubRepoDto(
            id = 42L,
            name = "MyVault",
            fullName = "octocat/MyVault",
            owner = GitHubOwnerDto(login = "octocat"),
            isPrivate = true,
            cloneUrl = "https://github.com/octocat/MyVault.git",
            defaultBranch = "main",
        )

        val withSubfolder = CloneDraftState(
            selectedRepo = repo,
            selectedFolderPath = "/storage/emulated/0/Documents/Obsidian",
            cloneIntoSubfolder = true,
        )
        assertEquals(
            File("/storage/emulated/0/Documents/Obsidian", "MyVault").absolutePath,
            withSubfolder.effectiveTargetPath,
        )

        val alreadyNamed = CloneDraftState(
            selectedRepo = repo,
            selectedFolderPath = "/storage/emulated/0/Documents/MyVault",
            cloneIntoSubfolder = true,
        )
        assertEquals(
            File("/storage/emulated/0/Documents/MyVault").absolutePath,
            alreadyNamed.effectiveTargetPath,
        )

        val directFolder = CloneDraftState(
            selectedRepo = repo,
            selectedFolderPath = "/storage/emulated/0/Documents/Notes",
            cloneIntoSubfolder = false,
        )
        assertEquals(
            File("/storage/emulated/0/Documents/Notes").absolutePath,
            directFolder.effectiveTargetPath,
        )
    }

    @Test
    fun `sync log entity parses conflict file list and enums`() {
        val log = SyncLogEntity(
            vaultName = "octocat/MyVault",
            trigger = SyncTrigger.OBSIDIAN_OPEN.name,
            outcome = SyncOutcome.CONFLICT_RESOLVED.name,
            summary = "Pulled & auto-resolved 2 conflict(s)",
            conflictFilesCsv = "Daily/Note.sync-conflict-20261212-235000.md|Inbox.sync-conflict-20261212-235000.md",
        )

        assertEquals(SyncOutcome.CONFLICT_RESOLVED, log.outcomeEnum)
        assertEquals(2, log.conflictFiles.size)
        assertEquals("Daily/Note.sync-conflict-20261212-235000.md", log.conflictFiles[0])
    }

    @Test
    fun `vault entity and settings defaults are battery safe and single remote locked`() {
        val settings = ObsyncSettings()
        assertFalse(settings.isSignedIn)
        assertFalse(settings.masterEnabled)
        assertEquals("md.obsidian", settings.obsidianPackageName)

        val signedIn = settings.copy(
            accessToken = "ghp_123",
            authMethod = AuthMethod.PAT,
            githubUsername = "octocat",
        )
        assertTrue(signedIn.isSignedIn)

        val vault = VaultEntity(
            repoFullName = "octocat/MyVault",
            repoOwner = "octocat",
            repoName = "MyVault",
            cloneUrl = "https://github.com/octocat/MyVault.git",
            defaultBranch = "main",
            localPath = "/storage/emulated/0/Documents/Obsidian/MyVault",
            treeUri = "content://com.android.externalstorage.documents/tree/primary%3ADocuments%2FObsidian",
            lastSyncStatus = VaultSyncStatus.UP_TO_DATE.name,
        )
        assertEquals(VaultSyncStatus.UP_TO_DATE, vault.statusEnum)
    }

    @Test
    fun `ui state computes stream modes and setup card visibility accurately`() {
        val signedIn = ObsyncSettings(
            masterEnabled = true,
            accessToken = "ghp_123",
            authMethod = AuthMethod.PAT,
            githubUsername = "octocat",
        )
        val vault = VaultEntity(
            repoFullName = "octocat/MyVault",
            repoOwner = "octocat",
            repoName = "MyVault",
            cloneUrl = "https://github.com/octocat/MyVault.git",
            defaultBranch = "main",
            localPath = "/storage/emulated/0/Documents/Obsidian/MyVault",
            treeUri = "content://tree",
            lastSyncStatus = VaultSyncStatus.SYNCED.name,
        )
        val allPerms = SystemStatusState(
            hasAllFilesAccess = true,
            isAccessibilityEnabled = true,
            isBatteryOptimizationIgnored = true,
            cloneExistsOnDisk = true,
        )

        val readyState = ObsyncUiState(
            settings = signedIn,
            activeVault = vault,
            systemStatus = allPerms,
            isGitHubAuthValid = true,
        )
        assertTrue(readyState.isSetupComplete)
        assertTrue(readyState.isMasterActive)
        assertEquals(AsciiStreamMode.IDLE, readyState.streamMode)
        assertFalse(readyState.showRepoSetupCard)
        assertFalse(readyState.showPermissionsCard)

        val checkingState = readyState.copy(activeSyncPhase = SyncPhase.CHECKING)
        assertEquals(AsciiStreamMode.ACTIVE_PULL, checkingState.streamMode)

        val pullingState = readyState.copy(activeSyncPhase = SyncPhase.PULL)
        assertEquals(AsciiStreamMode.ACTIVE_PULL, pullingState.streamMode)

        val pushingState = readyState.copy(activeSyncPhase = SyncPhase.PUSH)
        assertEquals(AsciiStreamMode.ACTIVE_PUSH, pushingState.streamMode)

        val masterOffState = readyState.copy(settings = signedIn.copy(masterEnabled = false))
        assertFalse(masterOffState.isMasterActive)
        assertEquals(AsciiStreamMode.STOP, masterOffState.streamMode)

        val errorState = readyState.copy(
            activeVault = vault.copy(lastSyncStatus = VaultSyncStatus.ERROR.name),
        )
        assertEquals(AsciiStreamMode.STOP, errorState.streamMode)

        val unclonedState = readyState.copy(
            activeVault = null,
            systemStatus = allPerms.copy(cloneExistsOnDisk = false),
        )
        assertFalse(unclonedState.isSetupComplete)
        assertFalse(unclonedState.isMasterActive)
        assertEquals(AsciiStreamMode.STOP, unclonedState.streamMode)
        assertTrue(unclonedState.showRepoSetupCard)

        val expiredAuthState = readyState.copy(isGitHubAuthValid = false)
        assertFalse(expiredAuthState.isSetupComplete)
        assertFalse(expiredAuthState.isMasterActive)
        assertTrue(expiredAuthState.showGitHubAuthRenewalCard)
        assertFalse(expiredAuthState.showRepoSetupCard)

        val missingBatteryState = readyState.copy(
            systemStatus = allPerms.copy(isBatteryOptimizationIgnored = false),
        )
        assertTrue(missingBatteryState.isSetupComplete)
        assertTrue(missingBatteryState.isMasterActive)
        assertEquals(AsciiStreamMode.IDLE, missingBatteryState.streamMode)
        assertFalse(missingBatteryState.showPermissionsCard)

        val missingAccessibilityState = readyState.copy(
            systemStatus = allPerms.copy(isAccessibilityEnabled = false),
        )
        assertFalse(missingAccessibilityState.isSetupComplete)
        assertFalse(missingAccessibilityState.isMasterActive)
        assertEquals(AsciiStreamMode.STOP, missingAccessibilityState.streamMode)
        assertTrue(missingAccessibilityState.showPermissionsCard)
    }
}

package com.example.sync

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import androidx.work.WorkInfo
import androidx.work.WorkManager
import androidx.work.testing.WorkManagerTestInitHelper
import com.example.data.github.GitHubRepository
import com.example.data.local.ObsyncDatabase
import com.example.data.local.SyncOutcome
import com.example.data.local.SyncTrigger
import com.example.data.local.VaultEntity
import com.example.data.local.VaultSyncStatus
import com.example.data.prefs.AuthMethod
import com.example.data.prefs.ObsyncPreferences
import com.example.data.prefs.ObsyncSettings
import com.example.git.GitBinaryManager
import com.example.git.NativeGitExecutor
import com.example.git.ObsyncGitEngine
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.take
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class SyncBehaviorRobolectricTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    private lateinit var context: Context
    private lateinit var db: ObsyncDatabase
    private lateinit var preferences: ObsyncPreferences
    private lateinit var orchestrator: SyncOrchestrator

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        WorkManagerTestInitHelper.initializeTestWorkManager(context)
        PillToastBus.setAppInForeground(false)
        PillToastBus.setObsyncWindowActive(false)
        PillToastBus.isAccessibilityOverlayActive.value = true

        db = Room.inMemoryDatabaseBuilder(context, ObsyncDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        preferences = ObsyncPreferences(context)
        val gitEngine = ObsyncGitEngine(NativeGitExecutor(GitBinaryManager(context)))
        orchestrator = SyncOrchestrator(
            context = context,
            dao = db.obsyncDao(),
            preferences = preferences,
            gitEngine = gitEngine,
            gitHubRepository = GitHubRepository(preferences),
        )
    }

    @After
    fun tearDown() {
        NetworkMonitor.overrideIsOnlineForTests = null
        db.close()
    }

    @Test
    fun `offline sync emits only offline toast and never tries to sync`() = runBlocking {
        val vaultDir = tempFolder.newFolder("offline_vault")
        File(vaultDir, ".git").mkdirs()

        preferences.saveGitHubAuth(
            token = "ghp_test_token",
            method = AuthMethod.PAT,
            firebaseUid = "",
            username = "octocat",
            displayName = "Octocat",
            email = "octocat@example.com",
            avatarUrl = "",
        )
        preferences.setMasterEnabled(true)
        db.obsyncDao().upsertVault(
            VaultEntity(
                repoFullName = "octocat/Vault",
                repoOwner = "octocat",
                repoName = "Vault",
                cloneUrl = "https://github.com/octocat/Vault.git",
                defaultBranch = "main",
                localPath = vaultDir.absolutePath,
                treeUri = "",
                lastSyncStatus = VaultSyncStatus.SYNCED.name,
            ),
        )

        NetworkMonitor.overrideIsOnlineForTests = false

        val events = mutableListOf<PillToastEvent>()
        val collector = launch {
            PillToastBus.events.take(1).toList(events)
        }

        val result = orchestrator.performSync(
            trigger = SyncTrigger.OBSIDIAN_OPEN,
            showPillToast = true,
        )
        collector.join()

        assertEquals(SyncOutcome.FAILED, result.outcome)
        assertEquals(NetworkMonitor.OFFLINE_TOAST_MESSAGE, result.toastMessage)
        assertEquals(1, events.size)
        assertEquals("", events[0].message)
        assertEquals(PillToastTone.OFFLINE, events[0].tone)

        // Should not log spurious git failures or turn vault status red while offline
        val vaultAfter = db.obsyncDao().getActiveVault()!!
        assertEquals(VaultSyncStatus.SYNCED, vaultAfter.statusEnum)
        assertTrue(events.none { it.tone == PillToastTone.SYNCING })
    }

    @Test
    fun `online sync emits Syncing Vault chip first followed by outcome chip`() = runBlocking {
        val vaultDir = tempFolder.newFolder("online_vault")
        File(vaultDir, ".git").mkdirs()

        preferences.saveGitHubAuth(
            token = "ghp_test_token",
            method = AuthMethod.PAT,
            firebaseUid = "",
            username = "octocat",
            displayName = "Octocat",
            email = "octocat@example.com",
            avatarUrl = "",
        )
        preferences.setMasterEnabled(true)
        db.obsyncDao().upsertVault(
            VaultEntity(
                repoFullName = "octocat/Vault",
                repoOwner = "octocat",
                repoName = "Vault",
                cloneUrl = "https://github.com/octocat/Vault.git",
                defaultBranch = "main",
                localPath = vaultDir.absolutePath,
                treeUri = "",
            ),
        )

        NetworkMonitor.overrideIsOnlineForTests = true

        val events = mutableListOf<PillToastEvent>()
        val collector = async {
            PillToastBus.events.take(2).toList(events)
        }

        orchestrator.performSync(
            trigger = SyncTrigger.OBSIDIAN_EXIT,
            showPillToast = true,
        )
        collector.await()

        assertEquals(2, events.size)
        assertEquals("Saving changes...", events[0].message)
        assertEquals(PillToastTone.SYNCING, events[0].tone)
        // Second chip indicates final result (here failed because git binary isn't installed in Robolectric JVM)
        assertTrue(
            events[1].message.contains("failed", ignoreCase = true) ||
                events[1].message.contains("synced", ignoreCase = true) ||
                events[1].message.contains("saved", ignoreCase = true) ||
                events[1].message.contains("up to date", ignoreCase = true),
        )
    }

    @Test
    fun `updateAllSchedules cancels all background periodic work`() {
        val settings = ObsyncSettings(
            masterEnabled = true,
            watcherEnabled = true,
            periodicSyncEnabled = true,
        )
        SyncScheduler.updateAllSchedules(context, settings)

        val wm = WorkManager.getInstance(context)
        val etagWork = wm.getWorkInfosForUniqueWork("obsync_remote_etag_check").get()
        val periodicWork = wm.getWorkInfosForUniqueWork("obsync_periodic_sync").get()
        assertTrue(etagWork.none { it.state == WorkInfo.State.ENQUEUED || it.state == WorkInfo.State.RUNNING })
        assertTrue(periodicWork.none { it.state == WorkInfo.State.ENQUEUED || it.state == WorkInfo.State.RUNNING })
    }

    @Test
    fun `enqueueImmediateSync does not enqueue background work when offline`() {
        NetworkMonitor.overrideIsOnlineForTests = false

        SyncScheduler.enqueueImmediateSync(
            context = context,
            trigger = SyncTrigger.OBSIDIAN_OPEN,
            showPillToast = true,
        )

        val wm = WorkManager.getInstance(context)
        val immediateWork = wm.getWorkInfosForUniqueWork("obsync_immediate_sync").get()
        assertFalse(immediateWork.any { it.state == WorkInfo.State.ENQUEUED || it.state == WorkInfo.State.RUNNING })
    }
}

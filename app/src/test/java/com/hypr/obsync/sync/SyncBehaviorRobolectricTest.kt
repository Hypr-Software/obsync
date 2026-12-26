package com.hypr.obsync.sync

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import androidx.work.WorkInfo
import androidx.work.WorkManager
import androidx.work.testing.WorkManagerTestInitHelper
import com.hypr.obsync.R
import com.hypr.obsync.auth.TokenProvider
import com.hypr.obsync.data.github.DefaultGitHubRepository
import com.hypr.obsync.data.github.GitHubRepository
import com.hypr.obsync.data.local.ObsyncDatabase
import com.hypr.obsync.data.local.SyncOutcome
import com.hypr.obsync.data.local.SyncTrigger
import com.hypr.obsync.data.local.VaultEntity
import com.hypr.obsync.data.local.VaultSyncStatus
import com.hypr.obsync.data.prefs.AuthMethod
import com.hypr.obsync.data.prefs.ObsyncPreferences
import com.hypr.obsync.data.prefs.ObsyncSettings
import com.hypr.obsync.git.ObsyncGitEngine
import com.hypr.obsync.testing.FakeNativeGitExecutor
import com.hypr.obsync.testing.FakeObsyncPreferences
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.take
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File
import java.util.concurrent.TimeUnit

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class SyncBehaviorRobolectricTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    /** Safety net so a lost SharedFlow event can never hang CI for hours. */
    private companion object {
        const val TEST_TIMEOUT_MS = 10_000L
    }

    private lateinit var context: Context
    private lateinit var db: ObsyncDatabase
    private lateinit var preferences: ObsyncPreferences
    private lateinit var orchestrator: SyncOrchestrator
    private val gitExecutor = FakeNativeGitExecutor()

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        WorkManagerTestInitHelper.initializeTestWorkManager(context)
        PillToastBus.setAppInForeground(false)
        PillToastBus.setObsyncWindowActive(false)
        PillToastBus.isAccessibilityOverlayActive.value = true
        PillToastBus.dismiss()

        db = Room.inMemoryDatabaseBuilder(context, ObsyncDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        preferences = FakeObsyncPreferences()
        val gitEngine = ObsyncGitEngine(context, gitExecutor)
        orchestrator = DefaultSyncOrchestrator(
            context = context,
            dao = db.obsyncDao(),
            preferences = preferences,
            gitEngine = gitEngine,
            gitHubRepository = DefaultGitHubRepository(context, preferences),
            tokenProvider = TokenProvider { preferences.currentSettings().accessToken },
        )
    }

    @After
    fun tearDown() {
        NetworkMonitor.overrideIsOnlineForTests = null
        PillToastBus.dismiss()
        PillToastBus.schedulerForTests = null
        PillToastBus.clockForTests = null
        PillToastBus.setAppInForeground(false)
        PillToastBus.setObsyncWindowActive(false)
        PillToastBus.isAccessibilityOverlayActive.value = false
        db.close()
    }

    @Test
    fun `offline sync emits only offline toast and never tries to sync`() = runBlocking {
        withTimeout(TEST_TIMEOUT_MS) {
            val vaultDir = tempFolder.newFolder("offline_vault")
            File(vaultDir, ".git").mkdirs()

            preferences.saveGitHubAuth(
                token = "ghp_test_token",
                method = AuthMethod.PAT,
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
            val collector = launch(start = CoroutineStart.UNDISPATCHED) {
                PillToastBus.events.take(1).toList(events)
            }

            val result = orchestrator.performSync(
                trigger = SyncTrigger.OBSIDIAN_OPEN,
                showPillToast = true,
            )
            collector.join()

            assertEquals(SyncOutcome.FAILED, result.outcome)
            assertEquals(context.getString(R.string.offline_toast_message), result.toastMessage)
            assertEquals(1, events.size)
            assertEquals("", events[0].message)
            assertEquals(PillToastTone.OFFLINE, events[0].tone)

            // Should not log spurious git failures or turn vault status red while offline
            val vaultAfter = db.obsyncDao().getActiveVault()!!
            assertEquals(VaultSyncStatus.SYNCED, vaultAfter.statusEnum)
            assertTrue(events.none { it.tone == PillToastTone.SYNCING })
            assertTrue(
                "Expected no git commands while offline, got: ${gitExecutor.commands}",
                gitExecutor.commands.isEmpty(),
            )
        }
    }

    @Test
    fun `online sync emits Syncing Vault chip first followed by outcome chip`() = runBlocking {
        withTimeout(TEST_TIMEOUT_MS) {
            val vaultDir = tempFolder.newFolder("online_vault")
            File(vaultDir, ".git").mkdirs()

            preferences.saveGitHubAuth(
                token = "ghp_test_token",
                method = AuthMethod.PAT,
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
            val collector = async(start = CoroutineStart.UNDISPATCHED) {
                PillToastBus.events.take(2).toList(events)
            }

            orchestrator.performSync(
                trigger = SyncTrigger.OBSIDIAN_EXIT,
                showPillToast = true,
            )
            collector.await()

            assertEquals(2, events.size)
            assertEquals(context.getString(R.string.sync_pill_saving_changes), events[0].message)
            assertEquals(PillToastTone.SYNCING, events[0].tone)
            // Second chip indicates final result (here failed because git binary isn't installed in Robolectric JVM)
            assertTrue(
                events[1].message.contains("failed", ignoreCase = true) ||
                    events[1].message.contains("synced", ignoreCase = true) ||
                    events[1].message.contains("saved", ignoreCase = true) ||
                    events[1].message.contains("up to date", ignoreCase = true),
            )
        }
    }

    @Test
    fun `updateAllSchedules cancels all background periodic work`() {
        val settings = ObsyncSettings(
            masterEnabled = true,
            watcherEnabled = true,
        )
        SyncScheduler.updateAllSchedules(context, settings)

        val wm = WorkManager.getInstance(context)
        val etagWork = wm.getWorkInfosForUniqueWork("obsync_remote_etag_check").get(TEST_TIMEOUT_MS, TimeUnit.MILLISECONDS)
        val periodicWork = wm.getWorkInfosForUniqueWork("obsync_periodic_sync").get(TEST_TIMEOUT_MS, TimeUnit.MILLISECONDS)
        assertTrue(etagWork.none { it.state == WorkInfo.State.ENQUEUED || it.state == WorkInfo.State.RUNNING })
        assertTrue(periodicWork.none { it.state == WorkInfo.State.ENQUEUED || it.state == WorkInfo.State.RUNNING })
    }

    @Test
    fun `optimistic exit push emits no pill when there are no pending changes`() = runBlocking {
        withTimeout(TEST_TIMEOUT_MS) {
            val vaultDir = tempFolder.newFolder("clean_exit_vault")
            File(vaultDir, ".git").mkdirs()

            preferences.saveGitHubAuth(
                token = "ghp_test_token",
                method = AuthMethod.PAT,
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
                    hasUnpushedCommits = false,
                ),
            )

            NetworkMonitor.overrideIsOnlineForTests = true

            val events = mutableListOf<PillToastEvent>()
            val collector = launch(start = CoroutineStart.UNDISPATCHED) {
                PillToastBus.events.collect { events.add(it) }
            }

            val result = orchestrator.performOptimisticExitPush(
                showPillToast = true,
                checkStatusIfUncertain = false,
            )
            collector.cancel()

            assertEquals(SyncOutcome.ALREADY_UP_TO_DATE, result.outcome)
            assertTrue("Expected no pill toast on clean exit, got: $events", events.isEmpty())
        }
    }
}

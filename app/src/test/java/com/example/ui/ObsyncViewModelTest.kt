package com.example.ui

import android.app.Application
import android.content.Intent
import androidx.activity.ComponentActivity
import androidx.test.core.app.ApplicationProvider
import com.example.data.github.AuthorizedReposResult
import com.example.data.github.GitHubUserDto
import com.example.sync.NetworkMonitor
import com.example.testing.FakeAppContainer
import com.example.testing.FakeGitHubRepository
import com.example.testing.FakeObsyncPreferences
import com.example.testing.FakeSyncOrchestrator
import com.example.testing.FakeTapticSoundEngine
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class ObsyncViewModelTest {
    private val mainDispatcher = UnconfinedTestDispatcher()
    private val collectScope = CoroutineScope(SupervisorJob() + mainDispatcher)
    private var collectJob: Job? = null

    private lateinit var application: Application
    private lateinit var container: FakeAppContainer
    private lateinit var viewModel: ObsyncViewModel

    private val prefs: FakeObsyncPreferences get() = container.fakePreferences
    private val taptic: FakeTapticSoundEngine get() = container.fakeTapticSoundEngine
    private val repository: FakeGitHubRepository get() = container.fakeGitHubRepository
    private val orchestrator: FakeSyncOrchestrator get() = container.fakeSyncOrchestrator

    @Before
    fun setUp() {
        Dispatchers.setMain(mainDispatcher)
        application = ApplicationProvider.getApplicationContext()
        container = FakeAppContainer(application)
        viewModel = ObsyncViewModel(application, container)
        collectJob = collectScope.launch { viewModel.uiState.collect {} }
    }

    @After
    fun tearDown() {
        NetworkMonitor.overrideIsOnlineForTests = null
        collectJob?.cancel()
        collectScope.cancel()
        Dispatchers.resetMain()
    }

    @Test
    fun `starts onboarding at welcome when signed out with no vault`() {
        val state = viewModel.uiState.value
        assertTrue(state.onboarding.isActive)
        assertEquals(OnboardingStep.WELCOME, state.onboarding.currentStep)
        assertTrue(prefs.state.value.onboardingInProgress)
    }

    @Test
    fun `advanceOnboardingStep walks forward through every step and clamps at the last`() {
        val expected = listOf(
            OnboardingStep.CONNECT_GITHUB,
            OnboardingStep.SELECT_REPO,
            OnboardingStep.PERMISSIONS,
            OnboardingStep.LOCATION_AND_CLONE,
            OnboardingStep.LOCATION_AND_CLONE,
        )

        expected.forEach { next ->
            viewModel.advanceOnboardingStep()
            assertEquals(next, viewModel.uiState.value.onboarding.currentStep)
        }
    }

    @Test
    fun `goBackOnboardingStep returns to the previous step and plays the undo cue`() {
        viewModel.setOnboardingStep(OnboardingStep.PERMISSIONS)

        viewModel.goBackOnboardingStep()

        assertEquals(OnboardingStep.SELECT_REPO, viewModel.uiState.value.onboarding.currentStep)
        assertTrue(taptic.playedCues.contains(com.example.feedback.FeedbackCue.UNDO))
    }

    @Test
    fun `goBackOnboardingStep stays at welcome`() {
        viewModel.goBackOnboardingStep()

        assertEquals(OnboardingStep.WELCOME, viewModel.uiState.value.onboarding.currentStep)
    }

    @Test
    fun `setSoundEffectsEnabled persists the setting and plays a toggle cue`() {
        viewModel.setSoundEffectsEnabled(false)

        assertFalse(prefs.state.value.soundEffectsEnabled)
        assertEquals(listOf(false), taptic.toggles)
    }

    @Test
    fun `setHapticsEnabled persists the setting and plays a toggle cue`() {
        viewModel.setHapticsEnabled(false)

        assertFalse(prefs.state.value.hapticsEnabled)
        assertEquals(listOf(false), taptic.toggles)
    }

    @Test
    fun `setWatcherEnabled persists the setting`() {
        viewModel.setWatcherEnabled(false)

        assertFalse(prefs.state.value.watcherEnabled)
    }

    @Test
    fun `setMasterEnabled refuses to enable sync before setup is complete`() {
        viewModel.setMasterEnabled(true)

        assertFalse(prefs.state.value.masterEnabled)
        assertTrue(taptic.playedCues.contains(com.example.feedback.FeedbackCue.NUDGE))
    }

    @Test
    fun `signInWithPat rejects blank tokens without calling GitHub`() {
        viewModel.signInWithPat("   ")

        assertEquals("Enter a valid GitHub Personal Access Token.", viewModel.uiState.value.patErrorMessage)
        assertEquals(null, repository.lastPatToken)
        assertTrue(taptic.playedCues.contains(com.example.feedback.FeedbackCue.NUDGE))
    }

    @Test
    fun `signInWithPat success advances onboarding to select repository`() {
        NetworkMonitor.overrideIsOnlineForTests = true
        viewModel.setOnboardingStep(OnboardingStep.CONNECT_GITHUB)
        repository.patResult = Result.success(GitHubUserDto(login = "octocat"))
        repository.authorizedReposResult = AuthorizedReposResult.PatAuthorized(emptyList())

        viewModel.signInWithPat("  ghp_test_token  ")

        assertEquals("ghp_test_token", repository.lastPatToken)
        assertEquals(OnboardingStep.SELECT_REPO, viewModel.uiState.value.onboarding.currentStep)
        assertTrue(orchestrator.clearedAuthExpired.isNotEmpty())
        assertTrue(taptic.playedCues.contains(com.example.feedback.FeedbackCue.SEAL))
    }

    @Test
    fun `signInWithPat failure reports the error and does not advance`() {
        NetworkMonitor.overrideIsOnlineForTests = true
        viewModel.setOnboardingStep(OnboardingStep.CONNECT_GITHUB)
        repository.patResult = Result.failure(IllegalArgumentException("Bad credentials"))

        viewModel.signInWithPat("ghp_bad")

        assertEquals("Bad credentials", viewModel.uiState.value.patErrorMessage)
        assertEquals(OnboardingStep.CONNECT_GITHUB, viewModel.uiState.value.onboarding.currentStep)
        assertTrue(taptic.playedCues.contains(com.example.feedback.FeedbackCue.NUDGE))
    }

    @Test
    fun `openGitHubRepoPicker launches the GitHub App install url in a browser`() {
        val activity = Robolectric.buildActivity(ComponentActivity::class.java).setup().get()

        viewModel.openGitHubRepoPicker(activity)

        val started = shadowOf(activity).nextStartedActivity
        assertNotNull(started)
        assertEquals(Intent.ACTION_VIEW, started.action)
        assertEquals("https://github.com/apps/obsisync/installations/new", started.dataString)
    }
}

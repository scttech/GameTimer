package com.scttech.android.kotlin.gametimer.ui.home

import com.scttech.android.kotlin.gametimer.R
import com.scttech.android.kotlin.gametimer.TestWorld
import com.scttech.android.kotlin.gametimer.background.Readiness
import com.scttech.android.kotlin.gametimer.at
import com.scttech.android.kotlin.gametimer.domain.bank.BankBalance
import com.scttech.android.kotlin.gametimer.domain.bank.BankPool
import com.scttech.android.kotlin.gametimer.domain.device.DeviceAction
import com.scttech.android.kotlin.gametimer.domain.device.HdmiInput
import com.scttech.android.kotlin.gametimer.domain.session.PowerCutPolicy
import com.scttech.android.kotlin.gametimer.domain.session.SessionPhase
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import kotlinx.coroutines.launch
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds
import com.scttech.android.kotlin.gametimer.domain.device.DeviceFailure
import com.scttech.android.kotlin.gametimer.domain.device.TvStatus

@OptIn(ExperimentalCoroutinesApi::class)
class HomeViewModelTest {
    private val dispatcher = StandardTestDispatcher()

    @Before
    fun setUp() = Dispatchers.setMain(dispatcher)

    @After
    fun tearDown() = Dispatchers.resetMain()

    /** Collects the state (so the WhileSubscribed flow runs) and returns the current value on demand. */
    private fun TestScope.observe(vm: HomeViewModel): () -> HomeUiState {
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { vm.uiState.collect {} }
        return { vm.uiState.value }
    }

    @Test
    fun `readiness is re-checked when asked, so a permission changed in system settings shows up`() = runTest(dispatcher) {
        val world = TestWorld()
        val vm = world.newViewModel()
        val state = observe(vm)
        runCurrent()
        assertTrue(state().readiness.ready)
        world.readiness = Readiness(notificationsAllowed = false, batteryUnrestricted = true)
        assertTrue(state().readiness.ready) // not noticed until the screen resumes
        vm.refreshReadiness()
        runCurrent()
        assertFalse(state().readiness.notificationsAllowed)
        world.readiness = Readiness(notificationsAllowed = true, batteryUnrestricted = true)
        vm.refreshReadiness()
        runCurrent()
        assertTrue(state().readiness.ready)
    }

    @Test
    fun `starts empty and loaded`() = runTest(dispatcher) {
        val state = observe(TestWorld().newViewModel())
        runCurrent()
        assertTrue(state().loaded)
        assertTrue(state().children.isEmpty())
        assertNull(state().session)
    }

    @Test
    fun `adding a profile with a starting balance shows it`() = runTest(dispatcher) {
        val vm = TestWorld().newViewModel()
        val state = observe(vm)
        vm.addChild("Sam", 30)
        runCurrent()
        val summary = state().children.single()
        assertEquals("Sam", summary.child.name)
        assertEquals(BankBalance.of(30.minutes), summary.balance.earned)
    }

    @Test
    fun `a blank name is reported as invalid input`() = runTest(dispatcher) {
        val vm = TestWorld().newViewModel()
        val state = observe(vm)
        vm.addChild("  ", 10)
        runCurrent()
        assertEquals(R.string.error_invalid_input, state().message?.res)
        vm.dismissMessage()
        runCurrent()
        assertNull(state().message)
    }

    @Test
    fun `starting a session shows a countdown and stopping clears it`() = runTest(dispatcher) {
        val world = TestWorld()
        val vm = world.newViewModel()
        val state = observe(vm)
        vm.addChild("Sam", 10)
        runCurrent()
        vm.start(state().children.single().child.id, 5)
        runCurrent()

        val session = checkNotNull(state().session)
        assertEquals("Sam", session.childName)
        assertEquals(5.minutes, session.remaining)
        assertFalse(session.isFreePlay)
        assertTrue(world.devices.plug.on.value)

        world.clock.advanceBy(1.minutes)
        advanceTimeBy(1.seconds)
        runCurrent()
        assertEquals(4.minutes, state().session?.remaining)

        vm.stop()
        runCurrent()
        assertNull(state().session)
    }

    @Test
    fun `free play is flagged`() = runTest(dispatcher) {
        val vm = TestWorld().newViewModel()
        val state = observe(vm)
        vm.addChild("Sam", 10)
        runCurrent()
        vm.start(state().children.single().child.id, null)
        runCurrent()
        assertTrue(checkNotNull(state().session).isFreePlay)
    }

    @Test
    fun `starting more than the bank holds is rejected with a message`() = runTest(dispatcher) {
        val vm = TestWorld().newViewModel()
        val state = observe(vm)
        vm.addChild("Sam", 10)
        runCurrent()
        vm.start(state().children.single().child.id, 15)
        runCurrent()
        assertEquals(R.string.error_insufficient_balance, state().message?.res)
        assertNull(state().session)
    }

    @Test
    fun `the ticker expires the session and the TV is locked`() = runTest(dispatcher) {
        val world = TestWorld()
        val vm = world.newViewModel()
        val state = observe(vm)
        vm.addChild("Sam", 10)
        runCurrent()
        vm.start(state().children.single().child.id, null)
        runCurrent()

        world.clock.set(at(23, 10))
        advanceTimeBy(1.seconds)
        runCurrent()

        assertEquals(SessionPhase.Expired, state().session?.phase)
        assertEquals(HdmiInput(3), world.devices.tv.state.value.input)
        assertTrue(world.devices.tv.state.value.muted)

        vm.releaseLockout()
        runCurrent()
        assertNull(state().session)
        assertEquals(HdmiInput(2), world.devices.tv.state.value.input)
    }

    @Test
    fun `the power cut countdown runs while locked, then disappears once the plug is cut`() = runTest(dispatcher) {
        val world = TestWorld()
        world.settings.update { it.copy(session = it.session.copy(powerCut = PowerCutPolicy(true, 5.minutes))) }
        val vm = world.newViewModel()
        val state = observe(vm)
        vm.addChild("Sam", 10)
        runCurrent()
        vm.start(state().children.single().child.id, null)
        runCurrent()
        assertNull(state().session?.powerCutIn) // still playing

        world.clock.set(at(23, 12)) // 2 minutes after time ran out
        advanceTimeBy(1.seconds)
        runCurrent()
        assertEquals(SessionPhase.Expired, state().session?.phase)
        assertEquals(3.minutes, state().session?.powerCutIn)

        world.clock.set(at(23, 16))
        advanceTimeBy(1.seconds)
        runCurrent()
        assertEquals(SessionPhase.PowerCut, state().session?.phase)
        assertNull(state().session?.powerCutIn)
        assertEquals(false, world.devices.plug.on.value)
    }

    @Test
    fun `with the power cut off there is no countdown`() = runTest(dispatcher) {
        val world = TestWorld()
        val vm = world.newViewModel()
        val state = observe(vm)
        vm.addChild("Sam", 10)
        runCurrent()
        vm.start(state().children.single().child.id, null)
        runCurrent()
        world.clock.set(at(23, 12))
        advanceTimeBy(1.seconds)
        runCurrent()
        assertEquals(SessionPhase.Expired, state().session?.phase)
        assertNull(state().session?.powerCutIn)
        assertEquals(true, world.devices.plug.on.value)
    }

    @Test
    fun `pausing and resuming a child's earning shows on their card and syncs the background`() = runTest(dispatcher) {
        val world = TestWorld()
        val vm = world.newViewModel()
        val state = observe(vm)
        vm.addChild("Sam", 10)
        runCurrent()
        val id = state().children.single().child.id
        val syncs = world.background.syncs

        vm.pauseEarning(id, 90)
        runCurrent()
        assertEquals(world.clock.instant().plusSeconds(90 * 60), state().children.single().earningPausedUntil)
        assertTrue(world.background.syncs > syncs) // a pause during play moves the lockout

        vm.resumeEarning(id)
        runCurrent()
        assertNull(state().children.single().earningPausedUntil)
    }

    @Test
    fun `an unreachable TV shows an issue the parent can dismiss`() = runTest(dispatcher) {
        val world = TestWorld()
        val vm = world.newViewModel()
        val state = observe(vm)
        vm.addChild("Sam", 10)
        runCurrent()
        vm.start(state().children.single().child.id, null)
        runCurrent()
        world.devices.tv.unreachable = true
        world.clock.set(at(23, 10))
        advanceTimeBy(1.seconds)
        runCurrent()

        assertTrue(state().issues.any { it.action == DeviceAction.Lock })
        assertTrue(world.devices.tv.unreachable)
        vm.dismissIssues()
        runCurrent()
        assertTrue(state().issues.isEmpty())
    }

    @Test
    fun `a lockout found at startup is re-applied`() = runTest(dispatcher) {
        val world = TestWorld()
        val first = world.newViewModel()
        val firstState = observe(first)
        first.addChild("Sam", 10)
        runCurrent()
        first.start(firstState().children.single().child.id, null)
        runCurrent()
        world.clock.set(at(23, 10))
        advanceTimeBy(1.seconds)
        runCurrent()
        world.devices.tv.simulateUserSwitch(HdmiInput(2)) // the TV lost its lockout

        world.newViewModel() // the app restarts
        runCurrent()
        assertEquals(HdmiInput(3), world.devices.tv.state.value.input)
    }

    @Test
    fun `adjusting the bonus pool, renaming and deleting`() = runTest(dispatcher) {
        val vm = TestWorld().newViewModel()
        val state = observe(vm)
        vm.addChild("Sam", 10)
        runCurrent()
        val id = state().children.single().child.id

        vm.adjust(id, 15, BankPool.Bonus, "birthday")
        runCurrent()
        assertEquals(BankBalance.of(15.minutes), state().children.single().balance.bonus)

        vm.renameChild(id, "Samuel")
        runCurrent()
        assertEquals("Samuel", state().children.single().child.name)

        vm.deleteChild(id)
        runCurrent()
        assertTrue(state().children.isEmpty())
    }

    @Test
    fun `opening the app syncs the background service, so a lockout is picked back up`() = runTest(dispatcher) {
        val world = TestWorld()
        world.newViewModel()
        runCurrent()
        assertEquals(1, world.background.syncs)
    }

    @Test
    fun `every command that can change a session syncs the background service afterwards`() = runTest(dispatcher) {
        val world = TestWorld()
        val vm = world.newViewModel()
        runCurrent()
        val child = world.manager.addChild("Sam", 30.minutes)
        var expected = world.background.syncs

        for (command in listOf<() -> Unit>(
            { vm.start(child.id, 10) },
            { vm.adjust(child.id, -5, BankPool.Earned, "") }, // taking time away can bring the lockout forward
            { vm.extend(5) },
            { vm.stop() },
        )) {
            command()
            runCurrent()
            expected++
            assertEquals(expected, world.background.syncs)
        }
    }

    @Test
    fun `a refused command still syncs, so the service never trusts a stale picture`() = runTest(dispatcher) {
        val world = TestWorld()
        val vm = world.newViewModel()
        runCurrent()
        val before = world.background.syncs
        vm.stop() // there is no session
        runCurrent()
        assertEquals(before + 1, world.background.syncs)
    }

    @Test
    fun `a lost pairing is paired again without being asked`() = runTest(dispatcher) {
        val world = TestWorld()
        world.devices.tv.failure = DeviceFailure.NotPaired
        val vm = world.newViewModel()
        val state = observe(vm)
        vm.checkTv()
        runCurrent()
        assertEquals(TvStatus.Ready, state().tv)
        assertEquals(1, world.tvSetup.prompts)
    }

    @Test
    fun `an unanswered prompt is not put up again by itself`() = runTest(dispatcher) {
        val world = TestWorld()
        world.devices.tv.failure = DeviceFailure.NotPaired
        world.tvSetup.refusal = DeviceFailure.Unreachable
        val vm = world.newViewModel()
        val state = observe(vm)
        vm.checkTv()
        runCurrent()
        vm.checkTv()
        runCurrent()
        assertEquals(1, world.tvSetup.prompts)
        assertEquals(TvStatus.Problem(DeviceFailure.NotPaired), state().tv)
        world.tvSetup.refusal = null
        vm.pairTv()
        runCurrent()
        assertEquals(TvStatus.Ready, state().tv)
    }

    @Test
    fun `a TV that does not answer is not prompted`() = runTest(dispatcher) {
        val world = TestWorld()
        world.devices.tv.unreachable = true
        val vm = world.newViewModel()
        val state = observe(vm)
        vm.checkTv()
        runCurrent()
        assertEquals(TvStatus.Problem(DeviceFailure.Unreachable), state().tv)
        assertEquals(0, world.tvSetup.prompts)
    }

    @Test
    fun `a pairing that fails can be tried again`() = runTest(dispatcher) {
        val world = TestWorld()
        world.tvSetup.refusal = DeviceFailure.Unreachable
        val vm = world.newViewModel()
        val state = observe(vm)
        vm.pairTv()
        runCurrent()
        val problem = state().tv as TvStatus.Problem
        assertEquals(DeviceFailure.Unreachable, problem.reason)
        assertTrue(problem.canPair)
    }

    @Test
    fun `only problems pairing can solve offer it`() {
        assertTrue(TvStatus.Problem(DeviceFailure.NotPaired).canPair)
        assertFalse(TvStatus.Problem(DeviceFailure.Unreachable).canPair)
        assertFalse(TvStatus.Problem(DeviceFailure.CertificateChanged, afterPairing = true).canPair)
    }
}

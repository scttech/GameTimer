package com.scttech.android.kotlin.gametimer.ui.settings

import com.scttech.android.kotlin.gametimer.background.Readiness
import com.scttech.android.kotlin.gametimer.domain.InMemoryCredentialsStore
import com.scttech.android.kotlin.gametimer.domain.InMemoryGameTimeStore
import com.scttech.android.kotlin.gametimer.domain.MutableClock
import com.scttech.android.kotlin.gametimer.domain.session.GameTimeManager
import com.scttech.android.kotlin.gametimer.domain.session.SessionEventListener
import java.time.Instant
import java.time.ZoneOffset
import kotlin.time.Duration.Companion.minutes
import com.scttech.android.kotlin.gametimer.domain.InMemorySettingsStore
import com.scttech.android.kotlin.gametimer.domain.InMemoryTvPairingStore
import com.scttech.android.kotlin.gametimer.domain.device.DeviceException
import com.scttech.android.kotlin.gametimer.domain.device.Device
import com.scttech.android.kotlin.gametimer.domain.device.HdmiInput
import com.scttech.android.kotlin.gametimer.domain.device.fake.FakeTvClient
import com.scttech.android.kotlin.gametimer.domain.device.webos.DiscoveredTv
import com.scttech.android.kotlin.gametimer.domain.device.webos.TvDiscovery
import com.scttech.android.kotlin.gametimer.domain.device.webos.TvSetup
import com.scttech.android.kotlin.gametimer.domain.settings.TvPairing
import com.scttech.android.kotlin.gametimer.domain.settings.TvPairingStore
import kotlinx.coroutines.CompletableDeferred
import com.scttech.android.kotlin.gametimer.domain.device.fake.FakePlugClient
import com.scttech.android.kotlin.gametimer.domain.device.DeviceFailure
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Before
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class SettingsViewModelTest {
    private val dispatcher = StandardTestDispatcher()
    private val credentials = InMemoryCredentialsStore()
    private val plug = FakePlugClient(initiallyOn = true)
    private val settings = InMemorySettingsStore()
    private val tv = FakeTvClient()
    private val tvPairings = InMemoryTvPairingStore()
    private val setup = FakeTvSetup(tvPairings)
    private var discovered: List<DiscoveredTv> = emptyList()
    private val discovery = TvDiscovery { discovered }
    private val clock = MutableClock(Instant.parse("2026-01-05T23:00:00Z"))
    private val manager = GameTimeManager(
        store = InMemoryGameTimeStore(),
        clock = clock,
        zone = { ZoneOffset.UTC },
        rules = { settings.current().rules },
        settings = { settings.current().session },
        listener = SessionEventListener.None,
    )
    private var readiness = Readiness(notificationsAllowed = false, batteryUnrestricted = false)

    @Before
    fun setUp() = Dispatchers.setMain(dispatcher)

    @After
    fun tearDown() = Dispatchers.resetMain()

    private fun TestScope.viewModel(): SettingsViewModel {
        val vm = SettingsViewModel(settings, credentials, plug, tv, setup, tvPairings, discovery, { readiness }, manager)
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { vm.settings.collect {} }
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { vm.savedUsername.collect {} }
        return vm
    }

    @Test
    fun `settings load and update`() = runTest(dispatcher) {
        val vm = viewModel()
        runCurrent()
        assertEquals("192.168.4.61", vm.settings.value?.plug?.host)
        vm.update { it.copy(plug = it.plug.copy(host = "10.0.0.5")) }
        runCurrent()
        assertEquals("10.0.0.5", vm.settings.value?.plug?.host)
    }

    @Test
    fun `saving and removing the login`() = runTest(dispatcher) {
        val vm = viewModel()
        vm.saveLogin("  parent@example.com ", "s3cret")
        runCurrent()
        assertEquals("parent@example.com", vm.savedUsername.value)
        assertEquals("s3cret", credentials.plugCredentials()?.password)
        vm.clearLogin()
        runCurrent()
        assertNull(vm.savedUsername.value)
    }

    @Test
    fun `a good test reports the relay state and changes nothing`() = runTest(dispatcher) {
        val vm = viewModel()
        assertEquals(PlugTestState.Idle, vm.plugTest.value)
        vm.testPlug()
        runCurrent()
        assertEquals(PlugTestState.Success(on = true), vm.plugTest.value)
        assertEquals(true, plug.on.value)
    }

    @Test
    fun `a failed test reports why`() = runTest(dispatcher) {
        plug.unreachable = true
        val vm = viewModel()
        vm.testPlug()
        runCurrent()
        assertEquals(PlugTestState.Failed(DeviceFailure.Unreachable), vm.plugTest.value)
    }

    @Test
    fun `pairing goes through connecting and awaiting approval, then the pairing is stored`() = runTest(dispatcher) {
        val vm = viewModel()
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { vm.pairedTvHost.collect {} }
        vm.pairTv()
        runCurrent()
        assertEquals(TvPairState.AwaitingApproval, vm.tvPair.value)
        vm.pairTv() // a second press while waiting does nothing
        setup.approve()
        runCurrent()
        assertEquals(TvPairState.Idle, vm.tvPair.value)
        assertEquals("10.0.0.9", vm.pairedTvHost.value)
        assertEquals(1, setup.pairCalls)
    }

    @Test
    fun `finding a TV lists it and using it sets the address`() = runTest(dispatcher) {
        val vm = viewModel()
        discovered = listOf(DiscoveredTv("192.168.4.77", "WebOS/4.1.0 UPnP/1.0"))
        vm.findTv()
        runCurrent()
        assertEquals(TvSearchState.Done(discovered), vm.tvSearch.value)
        vm.useTv(discovered.first())
        runCurrent()
        assertEquals("192.168.4.77", vm.settings.value?.tv?.host)
        assertEquals(TvSearchState.Idle, vm.tvSearch.value)
    }

    @Test
    fun `finding nothing is reported as an empty result`() = runTest(dispatcher) {
        val vm = viewModel()
        vm.findTv()
        runCurrent()
        assertEquals(TvSearchState.Done(emptyList()), vm.tvSearch.value)
    }

    @Test
    fun `readiness starts from what the phone allows and is re-read on request`() = runTest(dispatcher) {
        val vm = viewModel()
        assertEquals(Readiness(notificationsAllowed = false, batteryUnrestricted = false), vm.readiness.value)
        assertEquals(false, vm.readiness.value.ready)
        readiness = Readiness(notificationsAllowed = true, batteryUnrestricted = true) // the parent allowed both
        vm.refreshReadiness()
        assertEquals(true, vm.readiness.value.ready)
    }

    @Test
    fun `the test warning is addressed to the first profile and sent in the chosen style`() = runTest(dispatcher) {
        val vm = viewModel()
        manager.addChild("Sam")
        manager.addChild("Alex")
        vm.sendTestWarning()
        runCurrent()
        assertEquals(TvTestState.WarningSent, vm.tvTest.value)
        assertEquals(listOf(5.minutes), tv.state.value.warnings)
        assertEquals(listOf<String?>("Sam"), tv.state.value.warnedNames)
    }

    @Test
    fun `the test warning works with no profiles yet, just without a name`() = runTest(dispatcher) {
        val vm = viewModel()
        vm.sendTestWarning()
        runCurrent()
        assertEquals(listOf<String?>(null), tv.state.value.warnedNames)
    }

    @Test
    fun `a test warning that cannot reach the TV says why`() = runTest(dispatcher) {
        tv.unreachable = true
        val vm = viewModel()
        vm.sendTestWarning()
        runCurrent()
        assertEquals(TvTestState.Failed(DeviceFailure.Unreachable), vm.tvTest.value)
    }

    @Test
    fun `a failed pairing says why`() = runTest(dispatcher) {
        val vm = viewModel()
        setup.failWith = DeviceFailure.Unreachable
        vm.pairTv()
        runCurrent()
        assertEquals(TvPairState.Failed(DeviceFailure.Unreachable), vm.tvPair.value)
    }

    @Test
    fun `forgetting the pairing clears it`() = runTest(dispatcher) {
        val vm = viewModel()
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { vm.pairedTvHost.collect {} }
        tvPairings.save("10.0.0.9", TvPairing("k", null))
        runCurrent()
        assertEquals("10.0.0.9", vm.pairedTvHost.value)
        vm.forgetTv()
        runCurrent()
        assertNull(vm.pairedTvHost.value)
    }

    @Test
    fun `the TV test reports the input being shown and changes nothing`() = runTest(dispatcher) {
        val vm = viewModel()
        tv.simulateUserSwitch(HdmiInput(2))
        vm.testTv()
        runCurrent()
        assertEquals(TvTestState.Success(HdmiInput(2)), vm.tvTest.value)
        assertEquals(false, tv.state.value.muted)
    }

    @Test
    fun `a failed TV test reports why`() = runTest(dispatcher) {
        val vm = viewModel()
        tv.unreachable = true
        vm.testTv()
        runCurrent()
        assertEquals(TvTestState.Failed(DeviceFailure.Unreachable), vm.tvTest.value)
    }
}

/** A TV setup the test controls: [pair] waits at the approval prompt until [approve] is called. */
private class FakeTvSetup(private val store: TvPairingStore) : TvSetup {
    var pairCalls = 0
    var failWith: DeviceFailure? = null
    private val approval = CompletableDeferred<Unit>()

    fun approve() = approval.complete(Unit)

    override suspend fun pair(onPrompt: () -> Unit) {
        pairCalls++
        failWith?.let { throw DeviceException(Device.Tv, it, "fake") }
        onPrompt()
        approval.await()
        store.save("10.0.0.9", TvPairing("key", null))
    }

    override suspend fun forgetPairing() = store.clear()
}

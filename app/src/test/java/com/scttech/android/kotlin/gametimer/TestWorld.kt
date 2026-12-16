package com.scttech.android.kotlin.gametimer

import com.scttech.android.kotlin.gametimer.background.BackgroundLauncher
import com.scttech.android.kotlin.gametimer.background.Readiness
import com.scttech.android.kotlin.gametimer.domain.InMemoryGameTimeStore
import com.scttech.android.kotlin.gametimer.domain.InMemorySettingsStore
import com.scttech.android.kotlin.gametimer.domain.MutableClock
import com.scttech.android.kotlin.gametimer.domain.device.Device
import com.scttech.android.kotlin.gametimer.domain.device.DeviceException
import com.scttech.android.kotlin.gametimer.domain.device.DeviceFailure
import com.scttech.android.kotlin.gametimer.domain.device.Enforcer
import com.scttech.android.kotlin.gametimer.domain.device.TvHealth
import com.scttech.android.kotlin.gametimer.domain.device.TvLocator
import com.scttech.android.kotlin.gametimer.domain.InMemoryTvPairingStore
import com.scttech.android.kotlin.gametimer.domain.device.webos.TvSetup
import com.scttech.android.kotlin.gametimer.domain.device.HdmiInput
import com.scttech.android.kotlin.gametimer.domain.device.fake.FakePlugClient
import com.scttech.android.kotlin.gametimer.domain.device.fake.FakeTvClient
import com.scttech.android.kotlin.gametimer.domain.session.GameTimeController
import com.scttech.android.kotlin.gametimer.domain.session.GameTimeManager
import com.scttech.android.kotlin.gametimer.ui.home.HomeViewModel
import java.time.Instant
import java.time.LocalDateTime
import java.time.ZoneOffset

fun at(h: Int, min: Int = 0, sec: Int = 0): Instant =
    LocalDateTime.of(2026, 1, 5, h, min, sec).toInstant(ZoneOffset.UTC)

/** The app's real logic wired to in-memory storage, a movable clock and fake devices. */
class TestWorld(start: Instant = at(23)) {
    val clock = MutableClock(start)
    val store = InMemoryGameTimeStore()
    val settings = InMemorySettingsStore()
    val devices = FakeDevices(FakeTvClient(HdmiInput(2)), FakePlugClient())
    val enforcer = Enforcer(devices.tv, devices.plug, settings, clock)
    val manager = GameTimeManager(
        store = store,
        clock = clock,
        zone = { ZoneOffset.UTC },
        rules = { settings.current().rules },
        settings = { settings.current().session },
        listener = enforcer,
    )
    val controller = GameTimeController(manager, enforcer)

    /** Counts the times the background service was asked to catch up with the session. */
    val background = RecordingBackgroundLauncher()

    /** What the phone currently allows; tests change it to see the home screen react. */
    var readiness = Readiness(notificationsAllowed = true, batteryUnrestricted = true)

    val tvSetup = FakeTvSetup(devices.tv)

    fun newViewModel() =
        HomeViewModel(controller, enforcer, background, TvHealth(devices.tv, tvSetup, TvLocator({ emptyList() }, settings, InMemoryTvPairingStore()))) { readiness }
}

class RecordingBackgroundLauncher : BackgroundLauncher {
    var syncs = 0
        private set

    override suspend fun sync() {
        syncs++
    }
}

/** Approving the prompt on this fake TV clears whatever it was refusing; set [refusal] to decline it. */
class FakeTvSetup(private val tv: FakeTvClient) : TvSetup {
    var refusal: DeviceFailure? = null
    var prompts = 0
        private set

    override suspend fun pair(onPrompt: () -> Unit) {
        prompts++
        onPrompt()
        refusal?.let { throw DeviceException(Device.Tv, it, "Pairing refused") }
        tv.failure = null
    }

    override suspend fun forgetPairing() = Unit
}

class FakeDevices(val tv: FakeTvClient, val plug: FakePlugClient)

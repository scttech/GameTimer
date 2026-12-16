package com.scttech.android.kotlin.gametimer.background

import android.app.Application
import androidx.test.core.app.ApplicationProvider
import com.scttech.android.kotlin.gametimer.domain.InMemoryGameTimeStore
import com.scttech.android.kotlin.gametimer.domain.InMemorySettingsStore
import com.scttech.android.kotlin.gametimer.domain.MutableClock
import com.scttech.android.kotlin.gametimer.domain.device.Enforcer
import com.scttech.android.kotlin.gametimer.domain.device.fake.FakePlugClient
import com.scttech.android.kotlin.gametimer.domain.device.fake.FakeTvClient
import com.scttech.android.kotlin.gametimer.domain.session.GameTimeManager
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import java.time.Instant
import java.time.ZoneOffset
import kotlin.time.Duration.Companion.minutes

@RunWith(RobolectricTestRunner::class)
class ServiceBackgroundLauncherTest {
    private val app: Application = ApplicationProvider.getApplicationContext()
    private val clock = MutableClock(Instant.parse("2026-01-05T23:00:00Z"))
    private val settings = InMemorySettingsStore()
    private val manager = GameTimeManager(
        store = InMemoryGameTimeStore(),
        clock = clock,
        zone = { ZoneOffset.UTC },
        rules = { settings.current().rules },
        settings = { settings.current().session },
        listener = Enforcer(FakeTvClient(), FakePlugClient(), settings, clock),
    )
    private val launcher = ServiceBackgroundLauncher(app, manager)

    @Test
    fun `with no session nothing is started`() = runBlocking {
        launcher.sync()
        assertNull(shadowOf(app).nextStartedService)
    }

    @Test
    fun `a live session starts the enforcement service`() = runBlocking {
        val child = manager.addChild("Sam", 10.minutes)
        manager.startSession(child.id, null)
        launcher.sync()
        assertEquals(EnforcementService::class.java.name, shadowOf(app).nextStartedService.component?.className)
    }

    @Test
    fun `a locked session keeps the service going too`() = runBlocking {
        val child = manager.addChild("Sam", 1.minutes)
        manager.startSession(child.id, null)
        clock.advanceBy(2.minutes)
        manager.reconcile()
        launcher.sync()
        assertEquals(EnforcementService::class.java.name, shadowOf(app).nextStartedService.component?.className)
    }
}

package com.scttech.android.kotlin.gametimer.background

import android.app.Notification
import android.app.NotificationManager
import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.scttech.android.kotlin.gametimer.domain.device.Device
import com.scttech.android.kotlin.gametimer.domain.device.DeviceAction
import com.scttech.android.kotlin.gametimer.domain.device.DeviceFailure
import com.scttech.android.kotlin.gametimer.domain.device.DeviceIssue
import com.scttech.android.kotlin.gametimer.domain.session.Session
import com.scttech.android.kotlin.gametimer.domain.session.SessionPhase
import com.scttech.android.kotlin.gametimer.domain.session.SessionStatus
import com.scttech.android.kotlin.gametimer.domain.session.SessionTimeline
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import java.time.Instant

@RunWith(RobolectricTestRunner::class)
class SessionNotificationsTest {
    private val context: Context = ApplicationProvider.getApplicationContext()
    private val manager = context.getSystemService(NotificationManager::class.java)
    private val notifications = SessionNotifications(context).also { it.ensureChannels() }
    private val endsAt = Instant.ofEpochMilli(1_800_000_600_000)

    private fun status(phase: SessionPhase) = SessionStatus(
        Session(id = 1, childId = 1, startedAt = endsAt.minusSeconds(600), requestedDuration = null, phase = phase),
        SessionTimeline(null, null, endsAt, null),
        endsAt.minusSeconds(300),
    )

    private fun Notification.text(key: String) = extras.getCharSequence(key)?.toString()

    @Test
    fun `creates a quiet channel for the countdown and a loud one for problems`() {
        assertEquals(NotificationManager.IMPORTANCE_LOW, manager.getNotificationChannel(SessionNotifications.CHANNEL_SESSION).importance)
        assertEquals(NotificationManager.IMPORTANCE_HIGH, manager.getNotificationChannel(SessionNotifications.CHANNEL_ISSUES).importance)
    }

    @Test
    fun `a running session counts down to the lockout using the system chronometer`() {
        val n = notifications.session(status(SessionPhase.Running))
        assertEquals("Game time is running", n.text(Notification.EXTRA_TITLE))
        assertTrue(n.extras.getBoolean(Notification.EXTRA_SHOW_CHRONOMETER))
        assertTrue(n.extras.getBoolean(Notification.EXTRA_CHRONOMETER_COUNT_DOWN))
        assertEquals(endsAt.toEpochMilli(), n.`when`)
        assertTrue(n.flags and Notification.FLAG_ONGOING_EVENT != 0)
    }

    @Test
    fun `the last minute says so`() {
        assertEquals("Game time is almost up", notifications.session(status(SessionPhase.FinalWarning)).text(Notification.EXTRA_TITLE))
    }

    @Test
    fun `a lockout says the TV is locked and does not count down`() {
        for (phase in listOf(SessionPhase.Expired, SessionPhase.PowerCut)) {
            val n = notifications.session(status(phase))
            assertEquals("Time is up: the TV is locked", n.text(Notification.EXTRA_TITLE))
            assertFalse(n.extras.getBoolean(Notification.EXTRA_SHOW_CHRONOMETER))
        }
    }

    @Test
    fun `before the first pass it says it is checking`() {
        assertEquals("GameTimer is checking the session", notifications.session(null).text(Notification.EXTRA_TITLE))
    }

    @Test
    fun `tapping the notification opens the app`() {
        assertNotNull(notifications.session(status(SessionPhase.Running)).contentIntent)
    }

    private fun issue(action: DeviceAction, device: Device = Device.Tv) =
        DeviceIssue(device, action, Instant.EPOCH, DeviceFailure.Unreachable, null)

    @Test
    fun `a device problem is announced once, and withdrawn when it clears`() {
        val shown = mutableSetOf<Int>()
        val shadow = shadowOf(manager)
        val lock = issue(DeviceAction.Lock)

        notifications.syncIssues(listOf(lock), shown)
        assertEquals(1, shadow.size())
        val alert = shadow.allNotifications.single()
        assertEquals("The TV could not be locked. The kids can still watch.", alert.text(Notification.EXTRA_TITLE))
        assertTrue(alert.text(Notification.EXTRA_TEXT)!!.startsWith("Nothing answered"))

        notifications.syncIssues(listOf(lock), shown) // the same problem again: no second alert
        assertEquals(1, shadow.size())

        notifications.syncIssues(listOf(lock, issue(DeviceAction.PlugOff, Device.Plug)), shown)
        assertEquals(2, shadow.size())

        notifications.syncIssues(emptyList(), shown)
        assertEquals(0, shadow.size())
        assertTrue(shown.isEmpty())
        assertNull(shadow.allNotifications.firstOrNull())
    }
}

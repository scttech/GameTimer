package com.scttech.android.kotlin.gametimer.background

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import java.time.Instant

@RunWith(RobolectricTestRunner::class)
class AlarmWakeSchedulerTest {
    private val context: Context = ApplicationProvider.getApplicationContext()
    private val alarms = shadowOf(context.getSystemService(AlarmManager::class.java))
    private val scheduler = AlarmWakeScheduler(context)

    @Test
    fun `schedules an exact alarm that works in Doze, aimed at our receiver`() {
        val at = Instant.ofEpochMilli(1_800_000_000_000)
        scheduler.scheduleWake(at)
        val alarm = checkNotNull(alarms.peekNextScheduledAlarm())
        assertEquals(at.toEpochMilli(), alarm.getTriggerAtMs())
        assertEquals(AlarmManager.RTC_WAKEUP, alarm.getType())
        assertTrue(alarm.isAllowWhileIdle())
        // The alarm's target is a broadcast to our receiver: the same pending intent can be looked up (not created).
        val target = PendingIntent.getBroadcast(
            context,
            0,
            Intent(context, ResumeReceiver::class.java).setAction(ResumeReceiver.ACTION_WAKE),
            PendingIntent.FLAG_NO_CREATE or PendingIntent.FLAG_IMMUTABLE,
        )
        assertNotNull(target)
    }

    @Test
    fun `a new wake-up replaces the old one, it does not add to it`() {
        scheduler.scheduleWake(Instant.ofEpochMilli(1_800_000_000_000))
        scheduler.scheduleWake(Instant.ofEpochMilli(1_800_000_060_000))
        assertEquals(1, alarms.scheduledAlarms.size)
        assertEquals(1_800_000_060_000, alarms.peekNextScheduledAlarm()?.getTriggerAtMs())
    }

    @Test
    fun `null cancels the wake-up`() {
        scheduler.scheduleWake(Instant.ofEpochMilli(1_800_000_000_000))
        scheduler.scheduleWake(null)
        assertNull(alarms.peekNextScheduledAlarm())
    }
}

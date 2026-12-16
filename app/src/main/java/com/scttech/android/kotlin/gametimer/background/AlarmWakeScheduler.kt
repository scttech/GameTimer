package com.scttech.android.kotlin.gametimer.background

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import com.scttech.android.kotlin.gametimer.domain.session.WakeScheduler
import java.time.Instant

/**
 * The backstop for the in-process loop: an exact alarm that fires even in Doze and starts the service if the
 * process was frozen or killed. Only one is ever pending, for the session's next milestone.
 */
class AlarmWakeScheduler(context: Context) : WakeScheduler {
    private val alarms = context.getSystemService(AlarmManager::class.java)

    private val pending: PendingIntent = PendingIntent.getBroadcast(
        context,
        0,
        Intent(context, ResumeReceiver::class.java).setAction(ResumeReceiver.ACTION_WAKE),
        PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
    )

    override fun scheduleWake(at: Instant?) {
        if (at == null) {
            alarms.cancel(pending)
            return
        }
        // USE_EXACT_ALARM (a timer app qualifies) makes this always allowed; the inexact path is a safety net.
        if (alarms.canScheduleExactAlarms()) {
            alarms.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at.toEpochMilli(), pending)
        } else {
            alarms.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at.toEpochMilli(), pending)
        }
    }
}

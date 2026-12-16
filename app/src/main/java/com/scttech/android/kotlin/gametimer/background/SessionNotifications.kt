package com.scttech.android.kotlin.gametimer.background

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import com.scttech.android.kotlin.gametimer.MainActivity
import com.scttech.android.kotlin.gametimer.R
import com.scttech.android.kotlin.gametimer.domain.device.DeviceIssue
import com.scttech.android.kotlin.gametimer.domain.session.SessionPhase
import com.scttech.android.kotlin.gametimer.domain.session.SessionStatus
import com.scttech.android.kotlin.gametimer.ui.issueRes
import com.scttech.android.kotlin.gametimer.ui.messageRes

/** Builds the ongoing session notification and the "a device could not be controlled" alerts. */
class SessionNotifications(private val context: Context) {
    private val manager = context.getSystemService(NotificationManager::class.java)

    fun ensureChannels() {
        manager.createNotificationChannel(
            NotificationChannel(
                CHANNEL_SESSION,
                context.getString(R.string.channel_session),
                NotificationManager.IMPORTANCE_LOW,
            ),
        )
        manager.createNotificationChannel(
            NotificationChannel(
                CHANNEL_ISSUES,
                context.getString(R.string.channel_issues),
                NotificationManager.IMPORTANCE_HIGH,
            ),
        )
    }

    /**
     * The ongoing notification. While time runs it counts down to the lockout with the system's own chronometer
     * (so nothing needs updating every second); once locked it says so. [status] null is the brief moment before
     * the first pass has looked at the session.
     */
    fun session(status: SessionStatus?): Notification {
        val builder = Notification.Builder(context, CHANNEL_SESSION)
            .setSmallIcon(R.drawable.ic_stat_timer)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setCategory(Notification.CATEGORY_SERVICE)
            .setContentIntent(openApp())
        val phase = status?.session?.phase
        when {
            status == null || phase == null -> builder
                .setContentTitle(context.getString(R.string.notif_checking_title))

            phase.isLocked -> builder
                .setContentTitle(context.getString(R.string.notif_locked_title))
                .setContentText(context.getString(R.string.notif_locked_text))

            else -> builder
                .setContentTitle(
                    context.getString(
                        if (phase == SessionPhase.FinalWarning) R.string.notif_final_title else R.string.notif_running_title,
                    ),
                )
                .setContentText(context.getString(R.string.notif_running_text))
                .setShowWhen(true)
                .setUsesChronometer(true)
                .setChronometerCountDown(true)
                .setWhen(status.timeline.endsAt.toEpochMilli())
        }
        return builder.build()
    }

    fun update(status: SessionStatus?) {
        manager.notify(ID_SESSION, session(status))
    }

    /** Shows one alert per failing action, and removes the alerts whose problem has gone. */
    fun syncIssues(issues: List<DeviceIssue>, shown: MutableSet<Int>) {
        val current = issues.associateBy { it.device.ordinal * 100 + it.action.ordinal }
        (shown - current.keys).forEach { manager.cancel(ID_ISSUE_BASE + it) }
        shown.retainAll(current.keys)
        current.forEach { (key, issue) ->
            if (shown.add(key)) {
                manager.notify(
                    ID_ISSUE_BASE + key,
                    Notification.Builder(context, CHANNEL_ISSUES)
                        .setSmallIcon(R.drawable.ic_stat_timer)
                        .setContentTitle(context.getString(issue.action.issueRes()))
                        .setContentText(context.getString(issue.reason.messageRes()))
                        .setStyle(Notification.BigTextStyle().bigText(context.getString(issue.reason.messageRes())))
                        .setContentIntent(openApp())
                        .setAutoCancel(true)
                        .build(),
                )
            }
        }
    }

    private fun openApp(): PendingIntent = PendingIntent.getActivity(
        context,
        0,
        Intent(context, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP),
        PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
    )

    companion object {
        const val CHANNEL_SESSION = "session"
        const val CHANNEL_ISSUES = "issues"
        const val ID_SESSION = 1
        const val ID_ISSUE_BASE = 100
    }
}

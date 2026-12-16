package com.scttech.android.kotlin.gametimer.background

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.os.SystemClock
import android.view.View
import android.widget.RemoteViews
import com.scttech.android.kotlin.gametimer.MainActivity
import com.scttech.android.kotlin.gametimer.R
import com.scttech.android.kotlin.gametimer.domain.session.GameTimeController
import dagger.hilt.android.AndroidEntryPoint
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import java.time.Clock
import javax.inject.Inject
import kotlin.time.Duration.Companion.minutes

/** Builds the widget's views. It counts down with the system chronometer, so it needs no update every second. */
object SessionWidgetViews {
    fun build(context: Context, glance: SessionGlance, clock: Clock): RemoteViews {
        val views = RemoteViews(context.packageName, R.layout.widget_session)
        views.setOnClickPendingIntent(R.id.widget_root, openApp(context))
        val live = glance is SessionGlance.Playing
        views.setTextViewText(
            R.id.widget_status,
            context.getString(
                when (glance) {
                    SessionGlance.Idle -> R.string.widget_idle
                    is SessionGlance.Playing -> if (glance.finalWarning) R.string.widget_final else R.string.widget_playing
                    SessionGlance.Locked -> R.string.widget_locked
                },
            ),
        )
        views.setViewVisibility(R.id.widget_countdown, if (live) View.VISIBLE else View.GONE)
        views.setViewVisibility(R.id.widget_buttons, if (live) View.VISIBLE else View.GONE)
        if (glance is SessionGlance.Playing) {
            val remainingMs = glance.endsAt.toEpochMilli() - clock.millis()
            views.setChronometerCountDown(R.id.widget_countdown, true)
            views.setChronometer(R.id.widget_countdown, SystemClock.elapsedRealtime() + remainingMs, null, true)
            views.setOnClickPendingIntent(
                R.id.widget_extend,
                action(context, SessionWidgetProvider.ACTION_EXTEND),
            )
            views.setOnClickPendingIntent(R.id.widget_stop, action(context, SessionWidgetProvider.ACTION_STOP))
        }
        return views
    }

    private fun openApp(context: Context) = PendingIntent.getActivity(
        context,
        0,
        Intent(context, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP),
        PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
    )

    private fun action(context: Context, action: String) = PendingIntent.getBroadcast(
        context,
        0,
        Intent(context, SessionWidgetProvider::class.java).setAction(action),
        PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
    )
}

/**
 * The home screen widget: whether a session is running, a countdown, and +5 minutes and Stop buttons. Releasing a
 * lockout is deliberately not here; it is a tap in the app.
 */
@AndroidEntryPoint
class SessionWidgetProvider : AppWidgetProvider() {
    @Inject lateinit var relay: SessionStatusRelay

    @Inject lateinit var controller: GameTimeController

    @Inject lateinit var launcher: BackgroundLauncher

    @Inject lateinit var clock: Clock

    override fun onUpdate(context: Context, manager: AppWidgetManager, appWidgetIds: IntArray) {
        val views = SessionWidgetViews.build(context, SessionGlance.of(relay.status.value), clock)
        manager.updateAppWidget(appWidgetIds, views)
    }

    override fun onReceive(context: Context, intent: Intent) {
        super.onReceive(context, intent) // the system's own widget broadcasts
        val action = intent.action
        if (action != ACTION_EXTEND && action != ACTION_STOP) return
        val result = goAsync()
        CoroutineScope(Dispatchers.Default).launch {
            try {
                // A command can fail (nothing running any more); the widget then simply refreshes below.
                runCatching {
                    if (action == ACTION_EXTEND) controller.extend(EXTEND_MINUTES.minutes) else controller.stop()
                }
                launcher.sync()
            } finally {
                result.finish()
            }
        }
    }

    companion object {
        const val ACTION_EXTEND = "com.scttech.android.kotlin.gametimer.WIDGET_EXTEND"
        const val ACTION_STOP = "com.scttech.android.kotlin.gametimer.WIDGET_STOP"
        const val EXTEND_MINUTES = 5

        /** Redraws every placed widget. */
        fun refresh(context: Context, glance: SessionGlance, clock: Clock) {
            val manager = AppWidgetManager.getInstance(context)
            val ids = manager.getAppWidgetIds(ComponentName(context, SessionWidgetProvider::class.java))
            if (ids.isEmpty()) return
            manager.updateAppWidget(ids, SessionWidgetViews.build(context, glance, clock))
        }
    }
}

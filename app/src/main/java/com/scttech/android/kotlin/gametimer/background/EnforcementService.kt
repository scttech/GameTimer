package com.scttech.android.kotlin.gametimer.background

import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.IBinder
import com.scttech.android.kotlin.gametimer.domain.device.Enforcer
import com.scttech.android.kotlin.gametimer.domain.session.EnforcementLoop
import com.scttech.android.kotlin.gametimer.domain.session.SessionStatus
import dagger.hilt.android.AndroidEntryPoint
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import java.time.Clock
import javax.inject.Inject

/**
 * Hosts the [EnforcementLoop] as a foreground service, so warnings, the lockout and its re-enforcement keep
 * happening with the app closed and the screen off. It runs only while a session is live or locked, and stops
 * itself when the loop has nothing left to do.
 */
@AndroidEntryPoint
class EnforcementService : Service() {
    @Inject lateinit var loop: EnforcementLoop

    @Inject lateinit var notifications: SessionNotifications

    @Inject lateinit var relay: SessionStatusRelay

    @Inject lateinit var enforcer: Enforcer

    @Inject lateinit var clock: Clock

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private var job: Job? = null

    override fun onCreate() {
        super.onCreate()
        isRunning = true
        notifications.ensureChannels()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        // Must be called promptly after startForegroundService, whatever happens next.
        startForeground(
            SessionNotifications.ID_SESSION,
            notifications.session(relay.status.value),
            ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE,
        )
        if (job?.isActive == true) {
            loop.nudge()
        } else {
            job = scope.launch {
                val watchers = launch { relay.status.collect { notifications.update(it); refreshSurfaces(it) } }
                val shown = mutableSetOf<Int>()
                val issues = launch { enforcer.issues.collect { notifications.syncIssues(it, shown) } }
                try {
                    loop.run()
                } finally {
                    watchers.cancel()
                    issues.cancel()
                }
                refreshSurfaces(null) // nothing is running any more
                stopForeground(STOP_FOREGROUND_REMOVE)
                stopSelf()
            }
        }
        // If the system kills the process, it brings the service back and the loop re-reads the persisted state.
        return START_STICKY
    }

    /** The tile and the widget show the same status as the notification. */
    private fun refreshSurfaces(status: SessionStatus?) {
        SessionWidgetProvider.refresh(this, SessionGlance.of(status), clock)
        SessionTileService.refresh(this)
    }

    override fun onDestroy() {
        isRunning = false
        scope.cancel()
        super.onDestroy()
    }

    companion object {
        @Volatile
        var isRunning: Boolean = false
            private set

        fun intent(context: Context): Intent = Intent(context, EnforcementService::class.java)
    }
}

package com.scttech.android.kotlin.gametimer.background

import android.content.Context
import android.util.Log
import androidx.core.content.ContextCompat
import com.scttech.android.kotlin.gametimer.domain.session.GameTimeManager

/** Keeps the background service in step with the session: running while one is live or locked. */
interface BackgroundLauncher {
    /**
     * Call after anything that can change a session. Starts the service if a session needs enforcing, or, if the
     * service is already running, wakes it so it notices the change (an extension, a stop, a release) at once.
     */
    suspend fun sync()
}

class ServiceBackgroundLauncher(
    private val context: Context,
    private val manager: GameTimeManager,
) : BackgroundLauncher {
    override suspend fun sync() {
        val needed = manager.currentSession() != null
        if (!needed && !EnforcementService.isRunning) return
        try {
            ContextCompat.startForegroundService(context, EnforcementService.intent(context))
        } catch (e: IllegalStateException) {
            // The system refused a foreground start (the app is not in a state that allows it). The exact alarm
            // still wakes us, and the next time the app is opened it tries again.
            Log.w(TAG, "Could not start the enforcement service", e)
        }
    }

    private companion object {
        const val TAG = "BackgroundLauncher"
    }
}

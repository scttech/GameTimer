package com.scttech.android.kotlin.gametimer.background

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import dagger.hilt.android.AndroidEntryPoint
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import javax.inject.Inject

/**
 * Starts the enforcement service when something other than the user opens the app: the exact alarm for the
 * session's next milestone, the phone finishing a reboot, or the app being updated. If a session is live or
 * locked the service resumes it, so a lockout survives all three.
 */
@AndroidEntryPoint
class ResumeReceiver : BroadcastReceiver() {
    @Inject
    lateinit var launcher: BackgroundLauncher

    override fun onReceive(context: Context, intent: Intent) {
        // Only our own alarm and the two system broadcasts count; anything else (a spoofed intent) is ignored.
        if (intent.action !in HANDLED_ACTIONS) return
        val result = goAsync()
        CoroutineScope(Dispatchers.Default).launch {
            try {
                launcher.sync()
            } finally {
                result.finish()
            }
        }
    }

    companion object {
        const val ACTION_WAKE = "com.scttech.android.kotlin.gametimer.WAKE"

        private val HANDLED_ACTIONS = setOf(ACTION_WAKE, Intent.ACTION_BOOT_COMPLETED, Intent.ACTION_MY_PACKAGE_REPLACED)
    }
}

package com.scttech.android.kotlin.gametimer.background

import android.app.NotificationManager
import android.content.Context
import android.os.PowerManager

/** What the phone allows the app to do in the background, which decides how reliable the lockout is. */
data class Readiness(
    /** Notifications may be shown: the session countdown and "the TV could not be locked" alerts. */
    val notificationsAllowed: Boolean,
    /** Battery optimization is off for the app, so the system does not delay or stop it while idle. */
    val batteryUnrestricted: Boolean,
) {
    val ready: Boolean get() = notificationsAllowed && batteryUnrestricted
}

fun interface ReadinessChecker {
    fun check(): Readiness
}

class AndroidReadinessChecker(private val context: Context) : ReadinessChecker {
    override fun check(): Readiness = Readiness(
        notificationsAllowed = context.getSystemService(NotificationManager::class.java).areNotificationsEnabled(),
        batteryUnrestricted = context.getSystemService(PowerManager::class.java)
            .isIgnoringBatteryOptimizations(context.packageName),
    )
}

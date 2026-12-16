package com.scttech.android.kotlin.gametimer.background

import com.scttech.android.kotlin.gametimer.domain.session.SessionPhase
import com.scttech.android.kotlin.gametimer.domain.session.SessionStatus
import java.time.Instant

/**
 * The few things the Quick Settings tile and the home screen widget show, derived from the session status. It
 * names no child, like the notification, because both surfaces can be read without unlocking the phone.
 */
sealed interface SessionGlance {
    data object Idle : SessionGlance

    /** Time is running; the lockout comes at [endsAt]. */
    data class Playing(val endsAt: Instant, val finalWarning: Boolean) : SessionGlance

    /** Time is up and the TV is locked until the parent releases it. */
    data object Locked : SessionGlance

    companion object {
        fun of(status: SessionStatus?): SessionGlance {
            val phase = status?.session?.phase ?: return Idle
            return when {
                phase == SessionPhase.Ended -> Idle
                phase.isLocked -> Locked
                else -> Playing(status.timeline.endsAt, finalWarning = phase == SessionPhase.FinalWarning)
            }
        }
    }
}

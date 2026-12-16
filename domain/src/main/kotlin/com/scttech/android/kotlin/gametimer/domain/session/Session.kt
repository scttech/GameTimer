package com.scttech.android.kotlin.gametimer.domain.session

import java.time.Instant
import kotlin.time.Duration

/** Ordered: a session only moves forward, except among the live phases after time is added. */
enum class SessionPhase {
    Running,
    FirstWarning,
    FinalWarning,

    /** Time is up and the TV lockout is active. */
    Expired,

    /** The optional power cut is due (the lockout stays active). */
    PowerCut,

    /** Stopped by the parent, or the lockout was released. */
    Ended,
    ;

    val isLive: Boolean get() = this <= FinalWarning
    val isLocked: Boolean get() = this == Expired || this == PowerCut
}

data class Session(
    val id: Long = 0,
    val childId: Long,
    val startedAt: Instant,
    /**
     * Requested play time, with warnings and a lockout when it runs out. Null is "free play": the child may use
     * everything in the bank, and the session ends (with the lockout) when the bank is empty.
     */
    val requestedDuration: Duration?,
    val phase: SessionPhase = SessionPhase.Running,
    /** When time ran out, once it has. The bank is settled up to this instant. */
    val expiredAt: Instant? = null,
    val endedAt: Instant? = null,
)

package com.scttech.android.kotlin.gametimer.domain.session

import java.time.Instant
import kotlin.time.Duration

/**
 * A milestone crossed by a session. [scheduledAt] is when it was due, which may be well before it was
 * noticed (phone asleep, app killed), so consumers can drop stale warnings.
 *
 * Events only drive notifications such as TV toasts. Lockout enforcement must be driven by persisted state
 * ([SessionPhase.isLocked]), never by whether an event was delivered.
 */
sealed interface SessionEvent {
    val sessionId: Long
    val childId: Long
    val scheduledAt: Instant

    data class Warning(
        override val sessionId: Long,
        override val childId: Long,
        override val scheduledAt: Instant,
        val remaining: Duration,
        /** Who is playing, so the TV can address them by name. */
        val childName: String? = null,
    ) : SessionEvent

    data class Expired(
        override val sessionId: Long,
        override val childId: Long,
        override val scheduledAt: Instant,
    ) : SessionEvent

    data class PowerCutDue(
        override val sessionId: Long,
        override val childId: Long,
        override val scheduledAt: Instant,
    ) : SessionEvent
}

fun interface SessionEventListener {
    suspend fun onEvent(event: SessionEvent)

    companion object {
        val None = SessionEventListener { }
    }
}

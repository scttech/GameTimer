package com.scttech.android.kotlin.gametimer.domain.session

import com.scttech.android.kotlin.gametimer.domain.device.Enforcer
import kotlin.time.Duration

/**
 * What the UI talks to: session commands from [GameTimeManager] plus the device actions that go with them.
 * Expiry, warnings and the power cut reach the devices through the manager's listener (the [Enforcer]).
 */
class GameTimeController(
    val manager: GameTimeManager,
    private val enforcer: Enforcer,
) {
    /** Starts a session. [duration] null is free play. A previous lockout is lifted and the PS4 gets power. */
    suspend fun start(childId: Long, duration: Duration?): Session {
        val wasLocked = manager.currentSession()?.phase?.isLocked == true
        val session = manager.startSession(childId, duration)
        if (wasLocked) enforcer.unlock()
        val name = manager.summaries().firstOrNull { it.child.id == childId }?.child?.name
        enforcer.onSessionStarted(name)
        return session
    }

    /** Stops the session. If it was locked this releases the lockout, so the TV goes back to the PS4. */
    suspend fun stop(): Session {
        val wasLocked = manager.currentSession()?.phase?.isLocked == true
        return manager.stopSession().also { if (wasLocked) enforcer.unlock() }
    }

    suspend fun releaseLockout() {
        val wasLocked = manager.currentSession()?.phase?.isLocked == true
        manager.releaseLockout()
        if (wasLocked) enforcer.unlock()
    }

    suspend fun extend(extra: Duration): Session = manager.extend(extra)

    /** Catches up with the clock. Events reach the devices through the manager's listener. */
    suspend fun reconcile() = manager.reconcile()

    /** Re-applies the lockout if the persisted state says one is active. */
    suspend fun enforceNow() = enforcer.enforce(manager.currentSession())
}

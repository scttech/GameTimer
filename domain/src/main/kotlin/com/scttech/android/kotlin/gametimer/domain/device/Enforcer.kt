package com.scttech.android.kotlin.gametimer.domain.device

import com.scttech.android.kotlin.gametimer.domain.session.Session
import com.scttech.android.kotlin.gametimer.domain.session.SessionEvent
import com.scttech.android.kotlin.gametimer.domain.session.SessionEventListener
import com.scttech.android.kotlin.gametimer.domain.session.SessionPhase
import com.scttech.android.kotlin.gametimer.domain.settings.SettingsStore
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import java.time.Clock
import java.time.Instant
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds

enum class DeviceAction { ShowStart, ShowWarning, Lock, Unlock, PlugOn, PlugOff }

/** Something the parent must know about: a TV or plug call that failed. */
data class DeviceIssue(
    val device: Device,
    val action: DeviceAction,
    val at: Instant,
    val reason: DeviceFailure,
    /** Technical detail for logs, not UI wording. */
    val detail: String?,
)

/**
 * Turns session events and state into actions on the TV and the plug.
 *
 * Fail-safe: a failed call never throws and is never dropped. It becomes a [DeviceIssue] for the UI to show, and
 * the remaining steps still run (muting still happens if switching input failed).
 */
class Enforcer(
    private val tv: TvClient,
    private val plug: PlugClient,
    private val settings: SettingsStore,
    private val clock: Clock,
    /** A warning older than this is not shown: "1 minute left" is wrong if it arrives 5 minutes late. */
    private val staleWarningAfter: Duration = 30.seconds,
) : SessionEventListener {
    private val mutableIssues = MutableStateFlow<List<DeviceIssue>>(emptyList())
    val issues: StateFlow<List<DeviceIssue>> = mutableIssues

    override suspend fun onEvent(event: SessionEvent) {
        when (event) {
            is SessionEvent.Warning -> {
                val age = clock.instant().toEpochMilli() - event.scheduledAt.toEpochMilli()
                if (age <= staleWarningAfter.inWholeMilliseconds) {
                    attempt(Device.Tv, DeviceAction.ShowWarning) { tv.showTimeWarning(event.remaining, event.childName) }
                }
            }
            is SessionEvent.Expired -> lock()
            is SessionEvent.PowerCutDue -> attempt(Device.Plug, DeviceAction.PlugOff) { plug.turnOff() }
        }
    }

    /** A session started: make sure the PS4 has power, and say so on the TV. */
    suspend fun onSessionStarted(childName: String? = null) {
        attempt(Device.Plug, DeviceAction.PlugOn) { plug.turnOn() }
        attempt(Device.Tv, DeviceAction.ShowStart) { tv.showSessionStarted(childName) }
    }

    /** Switches the TV to the lockout input and mutes it. */
    suspend fun lock() {
        val input = settings.current().tv.lockoutInput
        attempt(Device.Tv, DeviceAction.Lock) { tv.setMuted(true) }
        attempt(Device.Tv, DeviceAction.Lock) { tv.switchInput(input) }
    }

    /** Un-mutes the TV and switches back to the PS4. */
    suspend fun unlock() {
        val input = settings.current().tv.ps4Input
        attempt(Device.Tv, DeviceAction.Unlock) { tv.setMuted(false) }
        attempt(Device.Tv, DeviceAction.Unlock) { tv.switchInput(input) }
    }

    /**
     * Re-applies whatever the persisted state demands (use at app start, and for a "re-apply" button). This is
     * state-based on purpose: it does not depend on any event having been delivered.
     */
    suspend fun enforce(session: Session?) {
        if (session == null || !session.phase.isLocked) return
        lock()
        if (session.phase == SessionPhase.PowerCut) {
            attempt(Device.Plug, DeviceAction.PlugOff) { plug.turnOff() }
        }
    }

    /**
     * Keeps a lockout in place while it is active. Called every few seconds, so it only touches the devices when
     * something drifted: the TV is muted (cheap, and the remote can un-mute) and moved back to the lockout input
     * only if it is showing something else, and the plug is turned off again only if the power cut is due and
     * someone switched it back on. Like [enforce] it works from persisted state, not from events.
     */
    suspend fun maintain(session: Session?) {
        if (session == null || !session.phase.isLocked) return
        val input = settings.current().tv.lockoutInput
        attempt(Device.Tv, DeviceAction.Lock) {
            tv.setMuted(true)
            if (tv.currentInput() != input) tv.switchInput(input)
        }
        if (session.phase == SessionPhase.PowerCut) {
            attempt(Device.Plug, DeviceAction.PlugOff) { if (plug.isOn()) plug.turnOff() }
        }
    }

    fun clearIssues() {
        mutableIssues.value = emptyList()
    }

    private suspend fun attempt(device: Device, action: DeviceAction, block: suspend () -> Unit) {
        try {
            block()
            // A success of the same action clears its earlier failure.
            mutableIssues.update { list -> list.filterNot { it.device == device && it.action == action } }
        } catch (e: DeviceException) {
            val issue = DeviceIssue(device, action, clock.instant(), e.reason, e.message)
            mutableIssues.update { list -> list.filterNot { it.device == device && it.action == action } + issue }
        }
    }
}

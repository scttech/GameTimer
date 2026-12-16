package com.scttech.android.kotlin.gametimer.ui.home

import androidx.annotation.StringRes
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.scttech.android.kotlin.gametimer.R
import com.scttech.android.kotlin.gametimer.background.BackgroundLauncher
import com.scttech.android.kotlin.gametimer.background.Readiness
import com.scttech.android.kotlin.gametimer.background.ReadinessChecker
import com.scttech.android.kotlin.gametimer.domain.bank.BankPool
import com.scttech.android.kotlin.gametimer.domain.device.DeviceIssue
import com.scttech.android.kotlin.gametimer.domain.device.Enforcer
import com.scttech.android.kotlin.gametimer.domain.device.HdmiInput
import com.scttech.android.kotlin.gametimer.domain.device.TvHealth
import com.scttech.android.kotlin.gametimer.domain.device.TvStatus
import com.scttech.android.kotlin.gametimer.domain.session.ChildSummary
import com.scttech.android.kotlin.gametimer.domain.session.GameTimeController
import com.scttech.android.kotlin.gametimer.domain.session.GameTimeException
import com.scttech.android.kotlin.gametimer.domain.session.InsufficientBalanceException
import com.scttech.android.kotlin.gametimer.domain.session.NoActiveSessionException
import com.scttech.android.kotlin.gametimer.domain.session.SessionAlreadyActiveException
import com.scttech.android.kotlin.gametimer.domain.session.SessionPhase
import com.scttech.android.kotlin.gametimer.domain.session.UnknownChildException
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.merge
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import javax.inject.Inject
import kotlin.time.Duration
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds

/** A message for the parent, as a string resource so the ViewModel holds no display text. */
data class UiMessage(@StringRes val res: Int)

data class SessionUi(
    val childName: String,
    val phase: SessionPhase,
    /** Time until the session ends. Zero once it is locked. */
    val remaining: Duration,
    val isFreePlay: Boolean,
    /** Time until the PS4 plug is cut, while the TV is locked and the cut is still ahead. Null otherwise. */
    val powerCutIn: Duration? = null,
)

data class HomeUiState(
    val loaded: Boolean = false,
    val children: List<ChildSummary> = emptyList(),
    val session: SessionUi? = null,
    val issues: List<DeviceIssue> = emptyList(),
    val message: UiMessage? = null,
    val tv: TvStatus = TvStatus.Unchecked,
    /** What the phone still blocks for the background service. Everything allowed until checked. */
    val readiness: Readiness = Readiness(notificationsAllowed = true, batteryUnrestricted = true),
)

@HiltViewModel
class HomeViewModel @Inject constructor(
    private val controller: GameTimeController,
    private val enforcer: Enforcer,
    private val background: BackgroundLauncher,
    private val tvHealth: TvHealth,
    private val readinessChecker: ReadinessChecker,
) : ViewModel() {
    private val manager = controller.manager
    private val refresh = MutableSharedFlow<Unit>(extraBufferCapacity = 1, onBufferOverflow = BufferOverflow.DROP_OLDEST)
    private val message = MutableStateFlow<UiMessage?>(null)
    private val readiness = MutableStateFlow(readinessChecker.check())

    private val ticker = flow {
        while (true) {
            emit(Unit)
            delay(TICK)
        }
    }

    private data class Snapshot(val children: List<ChildSummary>, val session: SessionUi?)

    private val snapshots = merge(ticker, refresh).map {
        // The countdown is only a display. Every value is derived from timestamps, never from counting ticks.
        controller.reconcile()
        val children = manager.summaries()
        val status = manager.currentStatus()
        val session = status?.let {
            val name = children.firstOrNull { c -> c.child.id == it.session.childId }?.child?.name.orEmpty()
            val remaining = (it.timeline.endsAt.toEpochMilli() - it.now.toEpochMilli()).coerceAtLeast(0)
            SessionUi(
                childName = name,
                phase = it.session.phase,
                remaining = remaining.milliseconds,
                isFreePlay = it.session.requestedDuration == null,
                powerCutIn = it.timeline.powerCutAt
                    ?.takeIf { _ -> it.session.phase == SessionPhase.Expired }
                    ?.let { cutAt -> (cutAt.toEpochMilli() - it.now.toEpochMilli()).coerceAtLeast(0).milliseconds },
            )
        }
        Snapshot(children, session)
    }

    private val screen = combine(
        snapshots,
        enforcer.issues,
        message,
        readiness,
    ) { snapshot, issues, msg, ready ->
        HomeUiState(
            loaded = true,
            children = snapshot.children,
            session = snapshot.session,
            issues = issues,
            message = msg,
            readiness = ready,
        )
    }

    val uiState: StateFlow<HomeUiState> = combine(screen, tvHealth.status) { state, tv -> state.copy(tv = tv) }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), HomeUiState())

    /** The parent may have changed a permission in system settings; call when the screen comes back. */
    fun refreshReadiness() {
        readiness.value = readinessChecker.check()
    }

    /** Confirms the TV can be controlled (pairing again if needed), before a session depends on it. */
    fun checkTv() {
        viewModelScope.launch { tvHealth.check() }
    }

    /** Shows the approval prompt on the TV and waits for it. */
    fun pairTv() {
        viewModelScope.launch { tvHealth.pair() }
    }

    init {
        // Re-apply a lockout that the persisted state demands (for example after the app was killed).
        command { controller.enforceNow() }
    }

    fun addChild(name: String, startingMinutes: Int) = command {
        manager.addChild(name, startingMinutes.minutes)
    }

    fun renameChild(childId: Long, name: String) = command { manager.renameChild(childId, name) }

    fun deleteChild(childId: Long) = command { manager.deleteChild(childId) }

    fun adjust(childId: Long, minutes: Int, pool: BankPool, note: String) = command {
        manager.adjust(childId, minutes.minutes, note, pool)
    }

    /** [minutes] null starts free play. */
    fun start(childId: Long, minutes: Int?) = command { controller.start(childId, minutes?.minutes) }

    fun stop() = command { controller.stop() }

    fun extend(minutes: Int) = command { controller.extend(minutes.minutes) }

    fun pauseEarning(childId: Long, minutes: Int) = command { manager.pauseEarning(childId, minutes.minutes) }

    fun resumeEarning(childId: Long) = command { manager.resumeEarning(childId) }

    fun releaseLockout() = command { controller.releaseLockout() }

    fun reapplyLockout() = command { controller.enforceNow() }

    fun dismissMessage() {
        message.value = null
    }

    fun dismissIssues() = enforcer.clearIssues()

    private fun command(block: suspend () -> Unit) {
        viewModelScope.launch {
            try {
                block()
            } catch (e: GameTimeException) {
                message.value = UiMessage(e.toMessageRes())
            } catch (e: IllegalArgumentException) {
                // Domain validation of user input (blank name, amount out of range).
                message.value = UiMessage(R.string.error_invalid_input)
            }
            // A session may have started, stopped, been extended or had time taken away: have the background
            // service pick that up now rather than at its next scheduled wake-up.
            background.sync()
            refresh.tryEmit(Unit)
        }
    }

    private companion object {
        val TICK = 1.seconds
    }
}

@StringRes
private fun GameTimeException.toMessageRes(): Int = when (this) {
    is InsufficientBalanceException -> R.string.error_insufficient_balance
    is SessionAlreadyActiveException -> R.string.error_session_active
    is NoActiveSessionException -> R.string.error_no_session
    is UnknownChildException -> R.string.error_unknown_child
}

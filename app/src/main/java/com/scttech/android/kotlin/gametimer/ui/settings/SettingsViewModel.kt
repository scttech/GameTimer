package com.scttech.android.kotlin.gametimer.ui.settings

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.scttech.android.kotlin.gametimer.background.Readiness
import com.scttech.android.kotlin.gametimer.background.ReadinessChecker
import com.scttech.android.kotlin.gametimer.domain.device.DeviceException
import com.scttech.android.kotlin.gametimer.domain.device.DeviceFailure
import com.scttech.android.kotlin.gametimer.domain.device.HdmiInput
import com.scttech.android.kotlin.gametimer.domain.device.PlugClient
import com.scttech.android.kotlin.gametimer.domain.device.TvClient
import com.scttech.android.kotlin.gametimer.domain.device.webos.DiscoveredTv
import com.scttech.android.kotlin.gametimer.domain.device.webos.TvDiscovery
import com.scttech.android.kotlin.gametimer.domain.device.webos.TvSetup
import com.scttech.android.kotlin.gametimer.domain.device.kasa.KasaCredentials
import com.scttech.android.kotlin.gametimer.domain.session.GameTimeManager
import com.scttech.android.kotlin.gametimer.domain.settings.AppSettings
import com.scttech.android.kotlin.gametimer.domain.settings.CredentialsStore
import com.scttech.android.kotlin.gametimer.domain.settings.SettingsStore
import com.scttech.android.kotlin.gametimer.domain.settings.TvPairingStore
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import javax.inject.Inject
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds

/** The result of "Test connection" for the plug. */
sealed interface PlugTestState {
    data object Idle : PlugTestState

    data object Testing : PlugTestState

    /** The plug answered. [on] is its relay state. Nothing was switched. */
    data class Success(val on: Boolean) : PlugTestState

    data class Failed(val reason: DeviceFailure) : PlugTestState
}

/** Progress of "Pair with TV". Success is shown by the pairing status, not by a state here. */
sealed interface TvPairState {
    data object Idle : TvPairState

    data object Connecting : TvPairState

    /** The TV is showing its approval prompt. */
    data object AwaitingApproval : TvPairState

    data class Failed(val reason: DeviceFailure) : TvPairState
}

/** The result of "Find my TV". */
sealed interface TvSearchState {
    data object Idle : TvSearchState

    data object Searching : TvSearchState

    data class Done(val found: List<DiscoveredTv>) : TvSearchState
}

/** The result of "Test TV connection". */
sealed interface TvTestState {
    data object Idle : TvTestState

    data object Testing : TvTestState

    /** The TV answered. [input] is the HDMI input it is showing, or null if it shows something else. */
    data class Success(val input: HdmiInput?) : TvTestState

    /** A sample warning was sent. What it looks like is for the parent to judge on the TV screen. */
    data object WarningSent : TvTestState

    data class Failed(val reason: DeviceFailure) : TvTestState
}

@HiltViewModel
class SettingsViewModel @Inject constructor(
    private val store: SettingsStore,
    private val credentials: CredentialsStore,
    private val plug: PlugClient,
    private val tv: TvClient,
    private val tvSetup: TvSetup,
    private val tvPairings: TvPairingStore,
    private val tvDiscovery: TvDiscovery,
    private val readinessChecker: ReadinessChecker,
    private val manager: GameTimeManager,
) : ViewModel() {
    /** Null until the stored settings have loaded. */
    val settings: StateFlow<AppSettings?> =
        store.flow.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    /** The saved TP-Link email, or null. The password is never exposed. */
    val savedUsername: StateFlow<String?> =
        credentials.plugUsername.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    private val mutablePlugTest = MutableStateFlow<PlugTestState>(PlugTestState.Idle)
    val plugTest: StateFlow<PlugTestState> = mutablePlugTest

    /** The address of the TV we hold a pairing for, or null. */
    val pairedTvHost: StateFlow<String?> =
        tvPairings.pairedHost.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    private val mutableTvPair = MutableStateFlow<TvPairState>(TvPairState.Idle)
    val tvPair: StateFlow<TvPairState> = mutableTvPair

    private val mutableTvTest = MutableStateFlow<TvTestState>(TvTestState.Idle)
    val tvTest: StateFlow<TvTestState> = mutableTvTest

    private val mutableTvSearch = MutableStateFlow<TvSearchState>(TvSearchState.Idle)
    val tvSearch: StateFlow<TvSearchState> = mutableTvSearch

    private val mutableReadiness = MutableStateFlow(readinessChecker.check())

    /** Whether the phone lets the app run reliably in the background. Call [refreshReadiness] when returning. */
    val readiness: StateFlow<Readiness> = mutableReadiness

    fun refreshReadiness() {
        mutableReadiness.value = readinessChecker.check()
    }

    fun update(transform: (AppSettings) -> AppSettings) {
        viewModelScope.launch { store.update(transform) }
    }

    fun saveLogin(username: String, password: String) {
        viewModelScope.launch {
            credentials.savePlugCredentials(KasaCredentials(username.trim(), password))
            mutablePlugTest.value = PlugTestState.Idle
        }
    }

    fun clearLogin() {
        viewModelScope.launch {
            credentials.clearPlugCredentials()
            mutablePlugTest.value = PlugTestState.Idle
        }
    }

    /** Connects to the TV and waits for the viewer to approve this app on its screen. */
    fun pairTv() {
        if (mutableTvPair.value is TvPairState.Connecting || mutableTvPair.value is TvPairState.AwaitingApproval) return
        viewModelScope.launch {
            mutableTvPair.value = TvPairState.Connecting
            mutableTvTest.value = TvTestState.Idle
            mutableTvPair.value = try {
                tvSetup.pair(onPrompt = { mutableTvPair.value = TvPairState.AwaitingApproval })
                TvPairState.Idle
            } catch (e: DeviceException) {
                TvPairState.Failed(e.reason)
            }
        }
    }

    /**
     * Shows a sample "5 minutes left" warning on the TV, in the chosen style and addressed to the first profile, so
     * the parent can check how it looks without starting a session.
     */
    fun sendTestWarning() {
        viewModelScope.launch {
            mutableTvTest.value = TvTestState.Testing
            mutableTvTest.value = try {
                tv.showTimeWarning(TEST_WARNING_TIME, manager.children().firstOrNull()?.name)
                TvTestState.WarningSent
            } catch (e: DeviceException) {
                TvTestState.Failed(e.reason)
            }
        }
    }

    /** Looks for webOS TVs on the network. The parent picks one with [useTv]. */
    fun findTv() {
        if (mutableTvSearch.value == TvSearchState.Searching) return
        viewModelScope.launch {
            mutableTvSearch.value = TvSearchState.Searching
            mutableTvSearch.value = TvSearchState.Done(tvDiscovery.discover(SEARCH_TIME))
        }
    }

    /** Uses a found TV's address. An address that differs from the paired one means pairing is needed again. */
    fun useTv(tv: DiscoveredTv) {
        update { it.copy(tv = it.tv.copy(host = tv.host, deviceId = tv.id.orEmpty())) }
        mutableTvSearch.value = TvSearchState.Idle
    }

    fun forgetTv() {
        viewModelScope.launch {
            tvSetup.forgetPairing()
            mutableTvPair.value = TvPairState.Idle
            mutableTvTest.value = TvTestState.Idle
        }
    }

    /** Asks the TV which input it is showing. Read only: nothing is switched, muted or shown. */
    fun testTv() {
        viewModelScope.launch {
            mutableTvTest.value = TvTestState.Testing
            mutableTvTest.value = try {
                TvTestState.Success(tv.currentInput())
            } catch (e: DeviceException) {
                TvTestState.Failed(e.reason)
            }
        }
    }

    /** Reads the plug's relay state with the current address and login. Read only: nothing is switched. */
    fun testPlug() {
        viewModelScope.launch {
            mutablePlugTest.value = PlugTestState.Testing
            mutablePlugTest.value = try {
                PlugTestState.Success(plug.isOn())
            } catch (e: DeviceException) {
                PlugTestState.Failed(e.reason)
            }
        }
    }
}

private val SEARCH_TIME = 4.seconds
private val TEST_WARNING_TIME = 5.minutes

package com.scttech.android.kotlin.gametimer.domain.device.fake

import com.scttech.android.kotlin.gametimer.domain.device.Device
import com.scttech.android.kotlin.gametimer.domain.device.DeviceException
import com.scttech.android.kotlin.gametimer.domain.device.DeviceFailure
import com.scttech.android.kotlin.gametimer.domain.device.HdmiInput
import com.scttech.android.kotlin.gametimer.domain.device.PlugClient
import com.scttech.android.kotlin.gametimer.domain.device.TvClient
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import kotlin.time.Duration

/**
 * An in-memory TV for tests and for running the app with no hardware (M3). Set [unreachable] to make every call
 * fail, as an unreachable TV would.
 */
class FakeTvClient(initialInput: HdmiInput = HdmiInput(2)) : TvClient {
    data class State(
        val input: HdmiInput,
        val muted: Boolean = false,
        /** Every warning shown, oldest first. */
        val warnings: List<Duration> = emptyList(),
        /** The child each warning was addressed to, in the same order as [warnings]. */
        val warnedNames: List<String?> = emptyList(),
        /** The child named in each "timer started" notice, oldest first. */
        val startedNames: List<String?> = emptyList(),
    )

    private val mutableState = MutableStateFlow(State(initialInput))
    val state: StateFlow<State> = mutableState

    @Volatile
    var unreachable: Boolean = false

    /** Set to make the TV answer but refuse every call, for example [DeviceFailure.NotPaired]. */
    @Volatile
    var failure: DeviceFailure? = null

    /** How many times [switchInput] was called, so tests can tell "left alone" from "switched to the same input". */
    @Volatile
    var switchCount: Int = 0
        private set

    override suspend fun verify() = check()

    override suspend fun showTimeWarning(remaining: Duration, childName: String?) {
        check()
        mutableState.update { it.copy(warnings = it.warnings + remaining, warnedNames = it.warnedNames + childName) }
    }

    override suspend fun showSessionStarted(childName: String?) {
        check()
        mutableState.update { it.copy(startedNames = it.startedNames + childName) }
    }

    override suspend fun switchInput(input: HdmiInput) {
        check()
        switchCount++
        mutableState.update { it.copy(input = input) }
    }

    override suspend fun setMuted(muted: Boolean) {
        check()
        mutableState.update { it.copy(muted = muted) }
    }

    override suspend fun currentInput(): HdmiInput? {
        check()
        return mutableState.value.input
    }

    /** The kids pick an input with the remote. Works even while [unreachable] (the TV still obeys the remote). */
    fun simulateUserSwitch(input: HdmiInput) {
        mutableState.update { it.copy(input = input) }
    }

    private fun check() {
        failure?.let { throw DeviceException(Device.Tv, it, "The fake TV refused") }
        if (unreachable) throw DeviceException(Device.Tv, DeviceFailure.Unreachable, "The fake TV is unreachable")
    }
}

class FakePlugClient(initiallyOn: Boolean = true) : PlugClient {
    private val mutableOn = MutableStateFlow(initiallyOn)
    val on: StateFlow<Boolean> = mutableOn

    @Volatile
    var unreachable: Boolean = false

    override suspend fun turnOn() {
        check()
        mutableOn.value = true
    }

    override suspend fun turnOff() {
        check()
        mutableOn.value = false
    }

    override suspend fun isOn(): Boolean {
        check()
        return mutableOn.value
    }

    private fun check() {
        if (unreachable) throw DeviceException(Device.Plug, DeviceFailure.Unreachable, "The fake plug is unreachable")
    }
}

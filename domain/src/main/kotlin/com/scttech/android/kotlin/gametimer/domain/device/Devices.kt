package com.scttech.android.kotlin.gametimer.domain.device

import kotlin.time.Duration

/** An HDMI port on the TV, numbered as printed on it. */
@JvmInline
value class HdmiInput(val port: Int) {
    init {
        require(port in 1..4) { "HDMI port must be 1..4: $port" }
    }
}

enum class Device { Tv, Plug }

/** Why a device call failed, so the UI can say what to do about it without the domain holding display text. */
enum class DeviceFailure {
    /** Nothing answered: wrong address, device off, or not on this network. */
    Unreachable,

    /** No address (or no login) has been set up yet. */
    NotConfigured,

    /** The device answered but refused our login. */
    AuthFailed,

    /** The device answered but refused the command. */
    Rejected,

    /** The device answered with something we could not understand. */
    BadResponse,

    /** The TV has not been paired with this app yet, or it no longer accepts our saved key. */
    NotPaired,

    /** The TV presented a different certificate than the one trusted when it was paired. */
    CertificateChanged,
}

/** A TV or plug call failed. Never swallow this: tell the parent. */
class DeviceException(
    val device: Device,
    val reason: DeviceFailure,
    message: String,
    cause: Throwable? = null,
) : Exception(message, cause)

/** The TV. Each method throws [DeviceException] on failure. */
interface TvClient {
    /**
     * Proves the TV can be controlled right now, on a new connection so a pairing the TV has since dropped is
     * noticed. Changes nothing on the TV and never shows the pairing prompt on purpose.
     */
    suspend fun verify()

    /** Shows an on-screen notice that [remaining] time is left. The client owns the wording. */
    suspend fun showTimeWarning(remaining: Duration, childName: String? = null)

    /** Shows an on-screen notice that the timer has started. The client owns the wording. */
    suspend fun showSessionStarted(childName: String? = null)

    suspend fun switchInput(input: HdmiInput)

    suspend fun setMuted(muted: Boolean)

    /** The HDMI input being shown, or null if the TV is showing something else (a built-in app, the tuner). */
    suspend fun currentInput(): HdmiInput?
}

/** The smart plug powering the PS4. Each method throws [DeviceException] on failure. */
interface PlugClient {
    suspend fun turnOn()

    suspend fun turnOff()

    suspend fun isOn(): Boolean
}

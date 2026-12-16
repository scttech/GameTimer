package com.scttech.android.kotlin.gametimer.domain.settings

import com.scttech.android.kotlin.gametimer.domain.bank.BankRules
import com.scttech.android.kotlin.gametimer.domain.device.HdmiInput
import com.scttech.android.kotlin.gametimer.domain.device.kasa.KasaCredentials
import com.scttech.android.kotlin.gametimer.domain.session.SessionSettings
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds

/**
 * How to reach the TV. The webOS details are unverified until M5, so nothing is assumed: [Auto] tries both
 * ports and remembers which one answers.
 */
enum class TvConnectionMode { Auto, Secure, Plain }

/**
 * How a time warning is shown on the TV. A toast is a small notice that fades by itself and is easy to miss in the
 * middle of a game. An alert is a dialog centered on the screen that stays until someone presses OK on the remote
 * or [TvSettings.alertDuration] passes.
 */
enum class WarningStyle { Toast, Alert, Both }

/** Which Kasa protocol to speak. [Auto] detects it (M4). The user's plug model is not known yet. */
enum class PlugProtocol { Auto, Legacy, Klap }

data class TvSettings(
    /** The unused input the TV is switched to when time is up. */
    val lockoutInput: HdmiInput = HdmiInput(3),
    /** The input the PS4 is on. The TV is switched back to it when a lockout is released. */
    val ps4Input: HdmiInput = HdmiInput(2),
    /** Address of the TV on the home network. Blank until the parent sets it. */
    val host: String = "",
    val connection: TvConnectionMode = TvConnectionMode.Auto,
    val warningStyle: WarningStyle = WarningStyle.Alert,
    /** How long an alert stays on screen before the app removes it. Zero keeps it until OK is pressed. */
    val alertDuration: Duration = 30.seconds,
    /** The discovery identifier of the TV at [host], used to find it again if its address changes. Blank if unknown. */
    val deviceId: String = "",
) {
    init {
        require(!alertDuration.isNegative()) { "The alert duration cannot be negative" }
        require(lockoutInput != ps4Input) { "The lockout input must differ from the PS4 input" }
    }
}

data class PlugSettings(
    /** Address of the plug on the home network (this household's plug). Editable in the settings screen. */
    val host: String = "192.168.4.61",
    val protocol: PlugProtocol = PlugProtocol.Auto,
)

data class AppSettings(
    val rules: BankRules = BankRules.Default,
    val session: SessionSettings = SessionSettings(),
    val tv: TvSettings = TvSettings(),
    val plug: PlugSettings = PlugSettings(),
)

/** The TP-Link account login the plug needs for KLAP. Kept apart from [AppSettings] so it is never logged or shown. */
interface CredentialsStore {
    suspend fun plugCredentials(): KasaCredentials?

    /** The saved account email, or null. The password is never exposed to the UI. */
    val plugUsername: Flow<String?>

    suspend fun savePlugCredentials(credentials: KasaCredentials)

    suspend fun clearPlugCredentials()
}

interface SettingsStore {
    val flow: Flow<AppSettings>

    suspend fun current(): AppSettings = flow.first()

    /** Applies [transform] to the stored settings atomically. */
    suspend fun update(transform: (AppSettings) -> AppSettings)
}

/** What the TV gave us when it was paired: the key that proves we are approved, and its certificate's fingerprint. */
class TvPairing(val clientKey: String, val certSha256: String?) {
    override fun toString() = "TvPairing(clientKey=***, certSha256=$certSha256)"
}

/** Where the TV pairing is kept. The key is a secret, so implementations must store it encrypted. */
interface TvPairingStore {
    /** The address of the TV we are paired with, or null. */
    val pairedHost: kotlinx.coroutines.flow.Flow<String?>

    /** The pairing for [host], or null if we are paired with nothing or with a different address. */
    suspend fun load(host: String): TvPairing?

    suspend fun save(host: String, pairing: TvPairing)

    suspend fun clear()
}

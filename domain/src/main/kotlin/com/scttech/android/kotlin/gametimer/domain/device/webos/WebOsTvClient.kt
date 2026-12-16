package com.scttech.android.kotlin.gametimer.domain.device.webos

import com.scttech.android.kotlin.gametimer.domain.device.Device
import com.scttech.android.kotlin.gametimer.domain.device.DeviceException
import com.scttech.android.kotlin.gametimer.domain.device.DeviceFailure
import com.scttech.android.kotlin.gametimer.domain.device.HdmiInput
import com.scttech.android.kotlin.gametimer.domain.device.TvClient
import com.scttech.android.kotlin.gametimer.domain.settings.SettingsStore
import com.scttech.android.kotlin.gametimer.domain.settings.TvConnectionMode
import com.scttech.android.kotlin.gametimer.domain.settings.WarningStyle
import com.scttech.android.kotlin.gametimer.domain.settings.TvPairing
import com.scttech.android.kotlin.gametimer.domain.settings.TvPairingStore
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.io.IOException
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds

/** The one-time setup of a TV, kept apart from the commands the enforcer uses. */
interface TvSetup {
    /**
     * Connects and registers. If the TV does not know us it shows an approval prompt on screen: [onPrompt] is
     * called then, and this waits for the viewer to press OK. The resulting key is stored.
     */
    suspend fun pair(onPrompt: () -> Unit = {})

    /** Forgets the stored key and certificate. */
    suspend fun forgetPairing()
}

/**
 * The real LG webOS TV, driven by settings (address, connection mode) and the stored pairing. Both are read on every
 * call, so edits take effect at once. A dropped connection is reopened once before a command is reported failed.
 *
 * **Verified against** the `aiowebostv` and `bscpylgtv` sources for the message shapes. **Not yet verified on the
 * actual TV** (webOS 5.6.2): the port that answers, the input ids and the toast.
 */
class WebOsTvClient(
    private val settings: SettingsStore,
    private val pairings: TvPairingStore,
    private val sockets: SsapSocketFactory = OkHttpSsapSocketFactory(),
    private val promptTimeout: Duration = 60.seconds,
    /** Runs the delayed removal of an alert, so the command that showed it can return at once. */
    private val scope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.Default),
) : TvClient, TvSetup {
    private class Open(val host: String, val mode: TvConnectionMode, val session: SsapSession)

    private val lock = Mutex()
    private var open: Open? = null

    @Volatile
    private var alertId: String? = null

    @Volatile
    private var alertRemoval: Job? = null

    /** Which kind of connection worked last, per address, so Auto does not retry the other first. */
    private val detectedSecure = mutableMapOf<String, Boolean>()

    override suspend fun showTimeWarning(remaining: Duration, childName: String?) {
        val minutes = ((remaining.inWholeSeconds + 59) / 60).coerceAtLeast(1)
        val name = childName?.let(::cleanName)
        announce(toastText(minutes, name), alertText(minutes, name))
    }

    override suspend fun showSessionStarted(childName: String?) {
        val name = childName?.let(::cleanName)
        val text = if (name != null) "$name, your timer has started!" else "Your timer has started!"
        announce(text, text)
    }

    /** Shows a message in the style chosen in Settings. */
    private suspend fun announce(toastText: String, alertText: String) {
        val tv = settings.current().tv
        when (tv.warningStyle) {
            WarningStyle.Toast -> toast(toastText)
            WarningStyle.Both -> {
                toast(toastText)
                tryAlert(alertText, tv.alertDuration)
            }
            WarningStyle.Alert -> {
                // The warning must get through: if the TV will not show an alert, a toast is better than nothing.
                if (!tryAlert(alertText, tv.alertDuration)) toast(toastText)
            }
        }
    }

    /** One line, no control characters, and not so long that it fills the screen. */
    private fun cleanName(name: String): String? =
        name.filterNot { it.isISOControl() }.trim().take(MAX_NAME_LENGTH).ifEmpty { null }

    private fun amount(minutes: Long) = if (minutes == 1L) "1 minute" else "$minutes minutes"

    private fun toastText(minutes: Long, name: String?): String =
        (if (name != null) "$name: " else "") + "${amount(minutes)} of game time left"

    private fun alertText(minutes: Long, name: String?): String {
        val first = if (name != null) "$name, you have ${amount(minutes)} of game time left." else "${amount(minutes)} of game time left."
        return first + "\n" + if (minutes == 1L) "Save your game now!" else "Time to finish up soon!"
    }

    private suspend fun toast(text: String) {
        command("system.notifications/createToast", mapOf("message" to text, "iconData" to "", "iconExtension" to ""))
    }

    /**
     * Shows a centered alert and removes it after [stayFor] (zero: leaves it for OK). Returns false if the TV
     * refused or could not make sense of it, so the caller can fall back; an unreachable TV still throws.
     */
    private suspend fun tryAlert(text: String, stayFor: Duration): Boolean {
        closeAlert() // a new warning replaces an older one still on screen
        val reply = try {
            command("system.notifications/createAlert", mapOf("message" to text, "buttons" to listOf(mapOf("label" to "OK"))))
        } catch (e: DeviceException) {
            if (e.reason == DeviceFailure.Rejected || e.reason == DeviceFailure.BadResponse) return false
            throw e
        }
        val id = reply["alertId"] as? String ?: return false
        alertId = id
        if (stayFor.isPositive()) {
            alertRemoval = scope.launch {
                delay(stayFor)
                removeAlert()
            }
        }
        return true
    }

    /** Removes the alert we put up, if it is still there. Best effort: it may already have been dismissed. */
    private suspend fun closeAlert() {
        alertRemoval?.cancel()
        alertRemoval = null
        removeAlert()
    }

    /** Sends the close request for the alert on screen. (Not [closeAlert]: the removal job must not cancel itself.) */
    private suspend fun removeAlert() {
        val id = alertId ?: return
        alertId = null
        try {
            command("system.notifications/closeAlert", mapOf("alertId" to id))
        } catch (e: DeviceException) {
            // Already gone (someone pressed OK), or the TV is off: nothing left to clean up.
        }
    }

    override suspend fun verify() {
        lock.withLock { closeSession() }
        currentInput()
    }

    override suspend fun switchInput(input: HdmiInput) {
        command("tv/switchInput", mapOf("inputId" to "HDMI_${input.port}"))
    }

    override suspend fun setMuted(muted: Boolean) {
        command("audio/setMute", mapOf("mute" to muted))
    }

    override suspend fun currentInput(): HdmiInput? {
        val appId = command("com.webos.applicationManager/getForegroundAppInfo")["appId"] as? String ?: return null
        val port = HDMI_APP.matchEntire(appId)?.groupValues?.get(1)?.toIntOrNull() ?: return null
        return port.takeIf { it in 1..4 }?.let(::HdmiInput)
    }

    override suspend fun pair(onPrompt: () -> Unit) = lock.withLock {
        val host = configuredHost()
        val mode = settings.current().tv.connection
        closeSession()
        val existing = pairings.load(host)
        val (session, secure) = connect(host, mode, existing)
        try {
            val key = session.register(existing?.clientKey, allowPrompt = true, onPrompt = onPrompt, promptTimeout = promptTimeout)
            pairings.save(host, TvPairing(key, if (secure) session.certSha256 else null))
            open = Open(host, mode, session)
        } catch (e: Throwable) {
            session.close()
            throw failure(e)
        }
    }

    override suspend fun forgetPairing() = lock.withLock {
        closeSession()
        pairings.clear()
    }

    private suspend fun command(uri: String, payload: Map<String, Any?> = emptyMap()): Map<String, Any?> =
        lock.withLock {
            val host = configuredHost()
            val mode = settings.current().tv.connection
            var lastError: IOException? = null
            for (attempt in 1..2) {
                try {
                    return@withLock session(host, mode).request(uri, payload)
                } catch (e: IOException) {
                    // A dead connection: drop it and, the first time, reconnect and send again.
                    lastError = e
                    closeSession()
                    if (e is CertificateChangedException) break
                }
            }
            throw failure(checkNotNull(lastError))
        }

    private suspend fun session(host: String, mode: TvConnectionMode): SsapSession {
        open?.takeIf { it.host == host && it.mode == mode }?.let { return it.session }
        closeSession()
        val pairing = pairings.load(host)
            ?: throw DeviceException(Device.Tv, DeviceFailure.NotPaired, "This TV has not been paired yet")
        val (session, _) = connect(host, mode, pairing)
        try {
            session.register(pairing.clientKey, allowPrompt = false)
        } catch (e: Throwable) {
            session.close()
            throw e
        }
        open = Open(host, mode, session)
        return session
    }

    /** Opens a socket, trying the connection kinds the [mode] allows. Returns it and whether it is secure. */
    private suspend fun connect(
        host: String,
        mode: TvConnectionMode,
        pairing: TvPairing?,
    ): Pair<SsapSession, Boolean> {
        val candidates = when (mode) {
            TvConnectionMode.Plain -> listOf(false)
            TvConnectionMode.Secure -> listOf(true)
            // The reference library tries plain first and uses TLS if the TV insists on it.
            TvConnectionMode.Auto -> detectedSecure[host]?.let { listOf(it) } ?: listOf(false, true)
        }
        var lastError: IOException? = null
        for (secure in candidates) {
            try {
                val socket = sockets.open(host, secure, if (secure) pairing?.certSha256 else null)
                detectedSecure[host] = secure
                return SsapSession(socket) to secure
            } catch (e: CertificateChangedException) {
                throw failure(e)
            } catch (e: IllegalArgumentException) {
                throw DeviceException(Device.Tv, DeviceFailure.NotConfigured, "\"$host\" is not a usable TV address", e)
            } catch (e: IOException) {
                lastError = e
            }
        }
        throw failure(lastError ?: IOException("No connection"))
    }

    private suspend fun configuredHost(): String {
        val host = settings.current().tv.host.trim()
        if (host.isEmpty()) throw DeviceException(Device.Tv, DeviceFailure.NotConfigured, "No TV address is set")
        return host
    }

    private fun closeSession() {
        open?.session?.close()
        open = null
    }

    private fun failure(e: Throwable): Throwable = when (e) {
        is DeviceException -> e
        is CertificateChangedException ->
            DeviceException(Device.Tv, DeviceFailure.CertificateChanged, e.message ?: "Certificate changed", e)
        is IOException -> DeviceException(Device.Tv, DeviceFailure.Unreachable, "The TV did not answer: ${e.message}", e)
        else -> e
    }

    private companion object {
        const val MAX_NAME_LENGTH = 40
        val HDMI_APP = Regex("""com\.webos\.app\.hdmi(\d)(?:_pc)?""")
    }
}

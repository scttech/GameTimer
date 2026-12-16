package com.scttech.android.kotlin.gametimer.domain.device.kasa

import com.scttech.android.kotlin.gametimer.domain.device.Device
import com.scttech.android.kotlin.gametimer.domain.device.DeviceException
import com.scttech.android.kotlin.gametimer.domain.device.DeviceFailure
import com.scttech.android.kotlin.gametimer.domain.device.PlugClient
import com.scttech.android.kotlin.gametimer.domain.settings.CredentialsStore
import com.scttech.android.kotlin.gametimer.domain.settings.PlugProtocol
import com.scttech.android.kotlin.gametimer.domain.settings.SettingsStore

/** Builds the transport for one plug address and protocol. Replaceable in tests. */
fun interface KasaTransportFactory {
    fun create(host: String, protocol: PlugProtocol, credentials: suspend () -> KasaCredentials?): KasaTransport

    companion object {
        val Default = KasaTransportFactory { host, protocol, credentials ->
            when (protocol) {
                PlugProtocol.Legacy -> LegacyTransport(host)
                else -> KlapTransport(RawHttpClient(host), credentials)
            }
        }
    }
}

/**
 * The real plug, driven entirely by settings: the address, the protocol and the saved login are read on every call,
 * so editing them in the settings screen takes effect straight away.
 *
 * With [PlugProtocol.Auto] it tries KLAP first (what newer firmware speaks) and falls back to the legacy protocol
 * only if the plug does not answer KLAP. The choice that worked is remembered per address.
 */
class ConfiguredPlugClient(
    private val settings: SettingsStore,
    private val credentials: CredentialsStore,
    private val factory: KasaTransportFactory = KasaTransportFactory.Default,
) : PlugClient {
    private data class Key(val host: String, val protocol: PlugProtocol, val username: String?, val password: String?)

    private var cached: Pair<Key, KasaTransport>? = null
    private val detected = mutableMapOf<String, PlugProtocol>()

    override suspend fun turnOn() = withPlug { it.turnOn() }

    override suspend fun turnOff() = withPlug { it.turnOff() }

    override suspend fun isOn(): Boolean = withPlug { it.isOn() }

    private suspend fun <T> withPlug(block: suspend (PlugClient) -> T): T {
        val plug = settings.current().plug
        val host = plug.host.trim()
        if (host.isEmpty()) throw DeviceException(Device.Plug, DeviceFailure.NotConfigured, "No plug address is set")

        return when (plug.protocol) {
            PlugProtocol.Klap -> attempt(host, PlugProtocol.Klap, block)
            PlugProtocol.Legacy -> attempt(host, PlugProtocol.Legacy, block)
            PlugProtocol.Auto -> {
                val known = detected[host]
                if (known != null) {
                    attempt(host, known, block)
                } else {
                    try {
                        attempt(host, PlugProtocol.Klap, block).also { detected[host] = PlugProtocol.Klap }
                    } catch (klapFailure: DeviceException) {
                        if (klapFailure.reason != DeviceFailure.Unreachable && klapFailure.reason != DeviceFailure.BadResponse) {
                            throw klapFailure
                        }
                        try {
                            attempt(host, PlugProtocol.Legacy, block).also { detected[host] = PlugProtocol.Legacy }
                        } catch (legacyFailure: DeviceException) {
                            // Report why the newer protocol failed: that is what newer firmware speaks.
                            klapFailure.addSuppressed(legacyFailure)
                            throw klapFailure
                        }
                    }
                }
            }
        }
    }

    private suspend fun <T> attempt(host: String, protocol: PlugProtocol, block: suspend (PlugClient) -> T): T {
        val login = credentials.plugCredentials()
        val key = Key(host, protocol, login?.username, login?.password)
        val transport = cached?.takeIf { it.first == key }?.second ?: run {
            cached?.second?.close()
            factory.create(host, protocol) { credentials.plugCredentials() }.also { cached = key to it }
        }
        return block(KasaPlugClient(transport))
    }
}

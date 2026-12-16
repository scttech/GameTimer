package com.scttech.android.kotlin.gametimer.domain.device

import com.scttech.android.kotlin.gametimer.domain.device.webos.TvDiscovery
import com.scttech.android.kotlin.gametimer.domain.settings.SettingsStore
import com.scttech.android.kotlin.gametimer.domain.settings.TvPairingStore
import kotlin.time.Duration.Companion.seconds

/** Remembers which TV is in use by its discovery identifier, and follows it to a new address. */
class TvLocator(
    private val discovery: TvDiscovery,
    private val settings: SettingsStore,
    private val pairings: TvPairingStore,
) {
    /** Notes the identifier of the TV at the configured address, if it is not known yet. */
    suspend fun remember() {
        val tv = settings.current().tv
        if (tv.deviceId.isNotEmpty() || tv.host.isBlank()) return
        val id = discovery.discover(SEARCH_TIME).firstOrNull { it.host == tv.host.trim() }?.id ?: return
        settings.update { it.copy(tv = it.tv.copy(deviceId = id)) }
    }

    /**
     * Searches for the remembered TV. If it now has another address, saves that and moves the pairing with it: the
     * pinned certificate still has to match there, so another device cannot take its place. Returns whether the
     * address changed.
     */
    suspend fun relocate(): Boolean {
        val tv = settings.current().tv
        if (tv.deviceId.isEmpty()) return false
        val host = discovery.discover(SEARCH_TIME).firstOrNull { it.id == tv.deviceId }?.host ?: return false
        val oldHost = tv.host.trim()
        if (host == oldHost) return false
        pairings.load(oldHost)?.let { pairings.save(host, it) }
        settings.update { it.copy(tv = it.tv.copy(host = host)) }
        return true
    }

    private companion object {
        val SEARCH_TIME = 3.seconds
    }
}

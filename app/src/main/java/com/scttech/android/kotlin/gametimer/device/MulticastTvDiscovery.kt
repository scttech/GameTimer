package com.scttech.android.kotlin.gametimer.device

import android.content.Context
import android.net.wifi.WifiManager
import com.scttech.android.kotlin.gametimer.domain.device.webos.DiscoveredTv
import com.scttech.android.kotlin.gametimer.domain.device.webos.TvDiscovery
import kotlin.time.Duration

/** Runs [delegate] while holding a Wi-Fi multicast lock, which many phones need to receive discovery replies. */
class MulticastTvDiscovery(
    private val context: Context,
    private val delegate: TvDiscovery,
) : TvDiscovery {
    override suspend fun discover(timeout: Duration): List<DiscoveredTv> {
        val wifi = context.applicationContext.getSystemService(WifiManager::class.java)
        val lock = wifi?.createMulticastLock("gametimer-tv-discovery")?.apply { setReferenceCounted(false) }
        lock?.acquire()
        try {
            return delegate.discover(timeout)
        } finally {
            if (lock?.isHeld == true) lock.release()
        }
    }
}

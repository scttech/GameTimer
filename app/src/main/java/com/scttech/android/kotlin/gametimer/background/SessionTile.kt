package com.scttech.android.kotlin.gametimer.background

import android.app.PendingIntent
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.service.quicksettings.Tile
import android.service.quicksettings.TileService
import android.text.format.DateFormat
import androidx.annotation.StringRes
import com.scttech.android.kotlin.gametimer.MainActivity
import com.scttech.android.kotlin.gametimer.R
import dagger.hilt.android.AndroidEntryPoint
import java.util.Date
import javax.inject.Inject

/** What the tile shows: whether it is lit, and its second line (a resource, plus the end time when playing). */
data class TileModel(val active: Boolean, @StringRes val subtitle: Int, val endsAt: Date? = null)

fun tileModel(glance: SessionGlance): TileModel = when (glance) {
    SessionGlance.Idle -> TileModel(active = false, subtitle = R.string.tile_idle)
    is SessionGlance.Playing -> TileModel(
        active = true,
        subtitle = R.string.tile_playing,
        endsAt = Date(glance.endsAt.toEpochMilli()),
    )
    SessionGlance.Locked -> TileModel(active = true, subtitle = R.string.tile_locked)
}

/**
 * A Quick Settings tile that shows whether a session is running and when it ends. Tapping it opens the app:
 * starting, stopping and releasing need a choice of child or a deliberate tap, so they stay in the app.
 */
@AndroidEntryPoint
class SessionTileService : TileService() {
    @Inject
    lateinit var relay: SessionStatusRelay

    override fun onStartListening() {
        super.onStartListening()
        val tile = qsTile ?: return
        val model = tileModel(SessionGlance.of(relay.status.value))
        tile.state = if (model.active) Tile.STATE_ACTIVE else Tile.STATE_INACTIVE
        tile.label = getString(R.string.app_name)
        tile.subtitle = model.endsAt
            ?.let { getString(model.subtitle, DateFormat.getTimeFormat(this).format(it)) }
            ?: getString(model.subtitle)
        tile.updateTile()
    }

    override fun onClick() {
        super.onClick()
        startActivityAndCollapse(
            PendingIntent.getActivity(
                this,
                0,
                Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
            ),
        )
    }

    companion object {
        /** Asks the system to call [onStartListening] again, if the tile is on screen. */
        fun refresh(context: Context) {
            requestListeningState(context, ComponentName(context, SessionTileService::class.java))
        }
    }
}

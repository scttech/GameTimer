package com.scttech.android.kotlin.gametimer.background

import android.content.Context
import android.content.Intent
import android.view.View
import android.widget.Chronometer
import android.widget.FrameLayout
import android.widget.TextView
import androidx.test.core.app.ApplicationProvider
import com.scttech.android.kotlin.gametimer.R
import com.scttech.android.kotlin.gametimer.domain.session.Session
import com.scttech.android.kotlin.gametimer.domain.session.SessionPhase
import com.scttech.android.kotlin.gametimer.domain.session.SessionStatus
import com.scttech.android.kotlin.gametimer.domain.session.SessionTimeline
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.time.Clock
import java.time.Instant
import java.time.ZoneOffset

@RunWith(RobolectricTestRunner::class)
class SessionSurfacesTest {
    private val context: Context = ApplicationProvider.getApplicationContext()
    private val now = Instant.ofEpochMilli(1_800_000_300_000)
    private val endsAt = now.plusSeconds(300)
    private val clock = Clock.fixed(now, ZoneOffset.UTC)

    private fun status(phase: SessionPhase) = SessionStatus(
        Session(id = 1, childId = 1, startedAt = now.minusSeconds(300), requestedDuration = null, phase = phase),
        SessionTimeline(null, null, endsAt, null),
        now,
    )

    @Test
    fun `no session or an ended one is idle`() {
        assertEquals(SessionGlance.Idle, SessionGlance.of(null))
        assertEquals(SessionGlance.Idle, SessionGlance.of(status(SessionPhase.Ended)))
    }

    @Test
    fun `live phases are playing, and the last minute is marked`() {
        assertEquals(SessionGlance.Playing(endsAt, finalWarning = false), SessionGlance.of(status(SessionPhase.Running)))
        assertEquals(SessionGlance.Playing(endsAt, finalWarning = false), SessionGlance.of(status(SessionPhase.FirstWarning)))
        assertEquals(SessionGlance.Playing(endsAt, finalWarning = true), SessionGlance.of(status(SessionPhase.FinalWarning)))
    }

    @Test
    fun `a lockout and a power cut both read as locked`() {
        assertEquals(SessionGlance.Locked, SessionGlance.of(status(SessionPhase.Expired)))
        assertEquals(SessionGlance.Locked, SessionGlance.of(status(SessionPhase.PowerCut)))
    }

    @Test
    fun `the tile is lit while there is a session and shows the end time while playing`() {
        assertFalse(tileModel(SessionGlance.Idle).active)
        assertEquals(R.string.tile_idle, tileModel(SessionGlance.Idle).subtitle)
        val playing = tileModel(SessionGlance.Playing(endsAt, false))
        assertTrue(playing.active)
        assertEquals(endsAt.toEpochMilli(), playing.endsAt?.time)
        assertTrue(tileModel(SessionGlance.Locked).active)
        assertEquals(R.string.tile_locked, tileModel(SessionGlance.Locked).subtitle)
        assertNull(tileModel(SessionGlance.Locked).endsAt)
    }

    private fun inflate(glance: SessionGlance): android.view.ViewGroup {
        val parent = FrameLayout(context)
        return SessionWidgetViews.build(context, glance, clock).apply(context, parent) as android.view.ViewGroup
    }

    @Test
    fun `the widget counts down and offers the two buttons while playing`() {
        val view = inflate(SessionGlance.Playing(endsAt, false))
        assertEquals("Game time", view.findViewById<TextView>(R.id.widget_status).text.toString())
        val countdown = view.findViewById<Chronometer>(R.id.widget_countdown)
        assertEquals(View.VISIBLE, countdown.visibility)
        assertTrue(countdown.isCountDown)
        assertEquals(View.VISIBLE, view.findViewById<View>(R.id.widget_buttons).visibility)
    }

    @Test
    fun `the last minute is flagged on the widget`() {
        val view = inflate(SessionGlance.Playing(endsAt, finalWarning = true))
        assertEquals("Almost out of time", view.findViewById<TextView>(R.id.widget_status).text.toString())
    }

    @Test
    fun `a locked widget says so and has no stop or extend buttons, because releasing is done in the app`() {
        val view = inflate(SessionGlance.Locked)
        assertEquals("Time is up: the TV is locked", view.findViewById<TextView>(R.id.widget_status).text.toString())
        assertEquals(View.GONE, view.findViewById<View>(R.id.widget_buttons).visibility)
        assertEquals(View.GONE, view.findViewById<View>(R.id.widget_countdown).visibility)
    }

    @Test
    fun `an idle widget says nothing is running`() {
        val view = inflate(SessionGlance.Idle)
        assertEquals("No session running", view.findViewById<TextView>(R.id.widget_status).text.toString())
        assertEquals(View.GONE, view.findViewById<View>(R.id.widget_buttons).visibility)
    }

    @Test
    fun `tapping the widget opens the app`() {
        assertNotNull(SessionWidgetViews.build(context, SessionGlance.Idle, clock))
        val view = inflate(SessionGlance.Idle)
        assertTrue(view.findViewById<View>(R.id.widget_root).hasOnClickListeners())
    }

    /** The commands are injected by Hilt and not set here: reaching them would crash, so these prove they are not. */
    @Test
    fun `the widget ignores a stray or spoofed action`() {
        SessionWidgetProvider().onReceive(context, Intent())
        SessionWidgetProvider().onReceive(context, Intent("com.example.EVIL"))
    }
}

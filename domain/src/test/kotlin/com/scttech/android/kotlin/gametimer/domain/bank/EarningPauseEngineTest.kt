package com.scttech.android.kotlin.gametimer.domain.bank

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Instant
import java.time.LocalDateTime
import java.time.ZoneOffset
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds

class EarningPauseEngineTest {
    private val utc = ZoneOffset.UTC

    private fun at(h: Int, min: Int = 0): Instant = LocalDateTime.of(2026, 1, 5, h, min).toInstant(utc)

    private fun mins(n: Int) = BankBalance.of(n.minutes)

    private fun earned(start: Balance, from: Instant, to: Instant, playing: Boolean = false, pausedUntil: Instant? = null) =
        advance(start, from, to, playing, utc, BankRules.Default, pausedUntil).earned

    @Test
    fun `nothing is earned until the pause ends, then earning carries on`() {
        // 08:00 to 12:00 is 4 hours in the window: 5 minutes. Paused for the first two hours: 2.5 minutes.
        assertEquals(mins(5), earned(Balance.EMPTY, at(8), at(12)))
        assertEquals(BankBalance.of(150.seconds), earned(Balance.EMPTY, at(8), at(12), pausedUntil = at(10)))
    }

    @Test
    fun `a pause that covers the whole interval earns nothing`() {
        assertEquals(BankBalance.EMPTY, earned(Balance.EMPTY, at(8), at(10), pausedUntil = at(12)))
    }

    @Test
    fun `a pause that has already ended changes nothing`() {
        assertEquals(earned(Balance.EMPTY, at(8), at(12)), earned(Balance.EMPTY, at(8), at(12), pausedUntil = at(7)))
        assertEquals(earned(Balance.EMPTY, at(8), at(12)), earned(Balance.EMPTY, at(8), at(12), pausedUntil = at(8)))
    }

    @Test
    fun `a pause that runs past the start of the window only delays the part inside it`() {
        // 05:00 to 09:00: the window opens at 06:00. Paused until 07:00, so only 07:00 to 09:00 earns (2.5 min).
        assertEquals(BankBalance.of(150.seconds), earned(Balance.EMPTY, at(5), at(9), pausedUntil = at(7)))
    }

    @Test
    fun `playing during a pause spends time at the full rate, with no earning to offset it`() {
        val start = Balance(earned = mins(40))
        val paused = earned(start, at(10), at(10, 30), playing = true, pausedUntil = at(11))
        assertEquals(mins(10), paused) // exactly 30 minutes spent
        val unpaused = earned(start, at(10), at(10, 30), playing = true)
        assertTrue(unpaused.units > paused.units) // earning softens the fall when it is allowed
    }

    @Test
    fun `the bank runs out sooner when earning is paused`() {
        val start = Balance(earned = mins(30))
        val unpaused = balanceFallsTo(start, at(10), BankBalance.EMPTY, utc)
        val paused = balanceFallsTo(start, at(10), BankBalance.EMPTY, utc, pausedUntil = at(10, 20))
        assertTrue(paused < unpaused)
        // 20 minutes at the full rate, then 10 minutes' worth left at 47/48 per minute.
        val millisLeft = (mins(10).units + 46) / 47
        assertEquals(at(10, 20).plusMillis(millisLeft), paused)
    }

    @Test
    fun `a pause beyond the lockout leaves the full-rate fall the whole way`() {
        val start = Balance(earned = mins(30))
        assertEquals(at(10, 30), balanceFallsTo(start, at(10), BankBalance.EMPTY, utc, pausedUntil = at(12)))
    }
}

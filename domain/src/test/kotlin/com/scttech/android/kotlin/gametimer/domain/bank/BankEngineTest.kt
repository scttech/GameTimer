package com.scttech.android.kotlin.gametimer.domain.bank

import java.time.Instant
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.ZoneId
import kotlin.random.Random
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.time.Duration.Companion.hours
import kotlin.time.Duration.Companion.minutes

/** Earned-pool-only conveniences: most engine tests have no bonus time. */
private fun advance(
    balance: BankBalance,
    from: Instant,
    to: Instant,
    isPlaying: Boolean,
    zone: ZoneId,
    rules: BankRules = BankRules.Default,
): BankBalance = advance(Balance(earned = balance), from, to, isPlaying, zone, rules).earned

private fun balanceFallsTo(
    balance: BankBalance,
    from: Instant,
    threshold: BankBalance,
    zone: ZoneId,
    rules: BankRules = BankRules.Default,
): Instant = balanceFallsTo(Balance(earned = balance), from, threshold, zone, rules)

class BankEngineTest {
    private val ny = ZoneId.of("America/New_York")
    private val utc = ZoneId.of("UTC")

    private fun at(zone: ZoneId, y: Int, m: Int, d: Int, h: Int, min: Int = 0): Instant =
        LocalDateTime.of(y, m, d, h, min).atZone(zone).toInstant()

    private fun mins(n: Int) = BankBalance.of(n.minutes)

    private fun run(
        start: BankBalance,
        from: Instant,
        to: Instant,
        playing: Boolean = false,
        zone: ZoneId = utc,
        rules: BankRules = BankRules.Default,
    ) = advance(start, from, to, playing, zone, rules)

    @Test
    fun `full 16 hour window earns exactly 20 minutes`() {
        val result = run(BankBalance.EMPTY, at(utc, 2026, 1, 5, 6), at(utc, 2026, 1, 5, 22))
        assertEquals(mins(20), result)
    }

    @Test
    fun `a full day earns 20 minutes, nothing overnight`() {
        val result = run(BankBalance.EMPTY, at(utc, 2026, 1, 5, 0), at(utc, 2026, 1, 6, 0))
        assertEquals(mins(20), result)
    }

    @Test
    fun `nothing accrues between 22 and 06`() {
        val result = run(mins(10), at(utc, 2026, 1, 5, 22), at(utc, 2026, 1, 6, 6))
        assertEquals(mins(10), result)
    }

    @Test
    fun `earning is 5 minutes per 4 hours inside the window`() {
        val result = run(BankBalance.EMPTY, at(utc, 2026, 1, 5, 8), at(utc, 2026, 1, 5, 12))
        assertEquals(mins(5), result)
    }

    @Test
    fun `sub-millisecond earning is kept exactly, not rounded away`() {
        // 48 ms of window time earns exactly 1 ms.
        val from = at(utc, 2026, 1, 5, 8)
        val result = run(BankBalance.EMPTY, from, from.plusMillis(48))
        assertEquals(BankBalance.ofMillis(1), result)
        assertEquals(1, result.millis)
        // 47 ms earns less than a whole millisecond but is not lost.
        val partial = run(BankBalance.EMPTY, from, from.plusMillis(47))
        assertEquals(0, partial.millis)
        assertEquals(47, partial.units)
    }

    @Test
    fun `cap is hit part-way through a window and extra is lost`() {
        // 50 min + 20 min of earning would be 70, capped at 60.
        val result = run(mins(50), at(utc, 2026, 1, 5, 6), at(utc, 2026, 1, 5, 22))
        assertEquals(mins(60), result)
    }

    @Test
    fun `empty to full takes about three days`() {
        val twoDays = run(BankBalance.EMPTY, at(utc, 2026, 1, 5, 0), at(utc, 2026, 1, 7, 0))
        assertEquals(mins(40), twoDays)
        val threeDays = run(BankBalance.EMPTY, at(utc, 2026, 1, 5, 0), at(utc, 2026, 1, 8, 0))
        assertEquals(mins(60), threeDays)
    }

    @Test
    fun `a balance above a lowered cap is kept but earns nothing more`() {
        val instant = at(utc, 2026, 1, 5, 8)
        assertEquals(mins(75), run(mins(75), instant, instant))
        assertEquals(mins(75), run(mins(75), at(utc, 2026, 1, 5, 6), at(utc, 2026, 1, 5, 22)))
        // Playing still spends it.
        assertEquals(mins(65), run(mins(75), at(utc, 2026, 1, 5, 23), at(utc, 2026, 1, 5, 23, 10), playing = true))
    }

    @Test
    fun `a configurable cap changes where earning stops`() {
        val rules = BankRules(cap = 90.minutes)
        val fiveDays = run(BankBalance.EMPTY, at(utc, 2026, 1, 5, 0), at(utc, 2026, 1, 10, 0), rules = rules)
        assertEquals(mins(90), fiveDays)
    }

    @Test
    fun `session crossing 22 00 stops earning mid-session`() {
        // 21:30-22:30 playing from a full 60 min bank: 60 min of play, but only the first 30 min earn.
        // Result is exactly the 30 min of window earning (1 unit/ms): 30 * 60_000 units.
        val result = run(mins(60), at(utc, 2026, 1, 5, 21, 30), at(utc, 2026, 1, 5, 22, 30), playing = true)
        assertEquals(30 * 60_000L, result.units)
        // 21:00-23:00 playing drains a full bank to zero.
        assertEquals(BankBalance.EMPTY, run(mins(60), at(utc, 2026, 1, 5, 21), at(utc, 2026, 1, 5, 23), playing = true))
    }

    @Test
    fun `session crossing 06 00 starts earning mid-session`() {
        // 05:45-06:15 playing from 60 min: 30 min of play, earning only for the last 15 min.
        val perMinute = 60_000L
        val expected = 60 * perMinute * 48 - 30 * perMinute * 48 + 15 * perMinute
        val result = run(mins(60), at(utc, 2026, 1, 5, 5, 45), at(utc, 2026, 1, 5, 6, 15), playing = true)
        assertEquals(expected, result.units)
        // From 30 min, 05:30-06:30 playing: 60 min of play cannot be covered by 30 min + ~0.6 min earning.
        assertEquals(BankBalance.EMPTY, run(mins(30), at(utc, 2026, 1, 5, 5, 30), at(utc, 2026, 1, 5, 6, 30), playing = true))
    }

    @Test
    fun `playing inside the window nets minus 47 over 48`() {
        // 48 minutes of play in the window costs 48 min and earns 1 min: net -47 min.
        val result = run(mins(60), at(utc, 2026, 1, 5, 10), at(utc, 2026, 1, 5, 10, 48), playing = true)
        assertEquals(mins(13), result)
    }

    @Test
    fun `balance hits zero mid-segment and stays at zero`() {
        val result = run(mins(5), at(utc, 2026, 1, 5, 23), at(utc, 2026, 1, 6, 1), playing = true)
        assertEquals(BankBalance.EMPTY, result)
    }

    @Test
    fun `zero or negative elapsed time changes nothing`() {
        val t = at(utc, 2026, 1, 5, 10)
        assertEquals(mins(10), run(mins(10), t, t, playing = true))
        assertEquals(mins(10), run(mins(10), t, t.minusSeconds(3600), playing = true))
        assertEquals(mins(10), run(mins(10), t, t.minusSeconds(3600)))
    }

    @Test
    fun `a week-long gap is capped and a week of play drains to zero`() {
        val from = at(utc, 2026, 1, 5, 0)
        val to = from.plusSeconds(7 * 24 * 3600)
        assertEquals(mins(60), run(BankBalance.EMPTY, from, to))
        assertEquals(BankBalance.EMPTY, run(mins(60), from, to, playing = true))
    }

    @Test
    fun `a very long gap gives the same capped answer`() {
        val from = at(utc, 2020, 1, 1, 0)
        val to = at(utc, 2026, 1, 1, 0)
        assertEquals(mins(60), run(BankBalance.EMPTY, from, to))
    }

    @Test
    fun `DST spring forward day still earns 20 minutes over 23 real hours`() {
        val from = at(ny, 2026, 3, 8, 0)
        val to = at(ny, 2026, 3, 9, 0)
        assertEquals(23.hours.inWholeMilliseconds, to.toEpochMilli() - from.toEpochMilli())
        assertEquals(mins(20), run(BankBalance.EMPTY, from, to, zone = ny))
    }

    @Test
    fun `DST fall back day still earns 20 minutes over 25 real hours`() {
        val from = at(ny, 2026, 11, 1, 0)
        val to = at(ny, 2026, 11, 2, 0)
        assertEquals(25.hours.inWholeMilliseconds, to.toEpochMilli() - from.toEpochMilli())
        assertEquals(mins(20), run(BankBalance.EMPTY, from, to, zone = ny))
    }

    @Test
    fun `window boundaries follow wall clock time across a DST change`() {
        // Window 00:00-04:00 is 3 real hours on spring forward and 5 on fall back.
        // Earning is 1 unit per ms, so units equal the window length in ms.
        val early = BankRules(windowStart = LocalTime.of(0, 0), windowEnd = LocalTime.of(4, 0))
        val spring = run(BankBalance.EMPTY, at(ny, 2026, 3, 8, 0), at(ny, 2026, 3, 9, 0), zone = ny, rules = early)
        assertEquals(3.hours.inWholeMilliseconds, spring.units)
        val fall = run(BankBalance.EMPTY, at(ny, 2026, 11, 1, 0), at(ny, 2026, 11, 2, 0), zone = ny, rules = early)
        assertEquals(5.hours.inWholeMilliseconds, fall.units)
    }

    @Test
    fun `window start inside the spring forward gap is shifted forward by java time`() {
        // 02:30 does not exist on 2026-03-08 in New York; java.time resolves it to 03:30 EDT.
        // The window is therefore 03:30-05:00 = 1.5 real hours.
        val odd = BankRules(windowStart = LocalTime.of(2, 30), windowEnd = LocalTime.of(5, 0))
        val result = run(BankBalance.EMPTY, at(ny, 2026, 3, 8, 0), at(ny, 2026, 3, 9, 0), zone = ny, rules = odd)
        assertEquals(90.minutes.inWholeMilliseconds, result.units)
    }

    @Test
    fun `different zones place the window at different instants`() {
        // 06:00-22:00 New York (EST, UTC-5) is 11:00-03:00 UTC. UTC 05:00-11:00 earns nothing there.
        val result = run(mins(1), at(utc, 2026, 1, 5, 5), at(utc, 2026, 1, 5, 11), zone = ny)
        assertEquals(mins(1), result)
    }

    @Test
    fun `splitting an interval anywhere gives the same result`() {
        val rnd = Random(42)
        val base = at(utc, 2026, 1, 1, 0).toEpochMilli()
        repeat(500) {
            val a = base + rnd.nextLong(0, 10L * 24 * 3600 * 1000)
            val c = a + rnd.nextLong(1, 5L * 24 * 3600 * 1000)
            val b = rnd.nextLong(a, c + 1)
            val playing = rnd.nextBoolean()
            val start = BankBalance(rnd.nextLong(0, BankRules.Default.capUnits + 1))
            val whole = advance(start, Instant.ofEpochMilli(a), Instant.ofEpochMilli(c), playing, ny)
            val mid = advance(start, Instant.ofEpochMilli(a), Instant.ofEpochMilli(b), playing, ny)
            val split = advance(mid, Instant.ofEpochMilli(b), Instant.ofEpochMilli(c), playing, ny)
            assertEquals("a=$a b=$b c=$c playing=$playing start=$start", whole, split)
        }
    }

    @Test
    fun `result is always within bounds and playing never beats idling`() {
        val rnd = Random(7)
        val base = at(utc, 2026, 1, 1, 0).toEpochMilli()
        repeat(500) {
            val a = Instant.ofEpochMilli(base + rnd.nextLong(0, 400L * 24 * 3600 * 1000))
            val c = a.plusSeconds(rnd.nextLong(0, 10L * 24 * 3600))
            val start = BankBalance(rnd.nextLong(0, BankRules.Default.capUnits + 1))
            val idle = advance(start, a, c, false, ny)
            val play = advance(start, a, c, true, ny)
            assertTrue(idle.units in 0..BankRules.Default.capUnits)
            assertTrue(play.units in 0..BankRules.Default.capUnits)
            assertTrue("idling never loses time", idle.units >= start.units)
            assertTrue(play.units <= idle.units)
        }
    }

    @Test
    fun `negative balance is rejected`() {
        val failure = runCatching { BankBalance(-1) }.exceptionOrNull()
        assertTrue(failure is IllegalArgumentException)
    }

    @Test
    fun `window rules reject an inverted window`() {
        val failure = runCatching { BankRules(windowStart = LocalTime.of(22, 0), windowEnd = LocalTime.of(6, 0)) }
            .exceptionOrNull()
        assertTrue(failure is IllegalArgumentException)
    }

}

class BalanceFallsToTest {
    private val utc = ZoneId.of("UTC")
    private fun at(h: Int, min: Int = 0): Instant = LocalDateTime.of(2026, 1, 5, h, min).atZone(utc).toInstant()

    @Test
    fun `outside the window the balance falls one minute per minute`() {
        val t = balanceFallsTo(BankBalance.of(10.minutes), at(23), BankBalance.EMPTY, utc)
        assertEquals(at(23, 10), t)
        assertEquals(at(23, 5), balanceFallsTo(BankBalance.of(10.minutes), at(23), BankBalance.of(5.minutes), utc))
    }

    @Test
    fun `inside the window earning slows the fall to 47 over 48`() {
        // 10 min = 28_800_000 units, falling 47 units/ms: ceil(28_800_000 / 47) ms.
        val t = balanceFallsTo(BankBalance.of(10.minutes), at(10), BankBalance.EMPTY, utc)
        assertEquals(at(10).plusMillis(612_766), t)
        // The balance really is empty then, but not one millisecond earlier.
        assertEquals(BankBalance.EMPTY, advance(BankBalance.of(10.minutes), at(10), t, true, utc))
        assertTrue(advance(BankBalance.of(10.minutes), at(10), t.minusMillis(1), true, utc).units > 0)
    }

    @Test
    fun `fall crossing 06 00 uses both rates`() {
        // 05:50 with 20 min: 10 min until 06:00 leaves 10 min, then the in-window rate applies.
        val t = balanceFallsTo(BankBalance.of(20.minutes), at(5, 50), BankBalance.EMPTY, utc)
        assertEquals(BankBalance.EMPTY, advance(BankBalance.of(20.minutes), at(5, 50), t, true, utc))
        assertTrue(t.isAfter(at(6, 10)))
        assertTrue(t.isBefore(at(6, 11)))
    }

    @Test
    fun `already at or below the threshold returns from`() {
        assertEquals(at(9), balanceFallsTo(BankBalance.of(3.minutes), at(9), BankBalance.of(5.minutes), utc))
        assertEquals(at(9), balanceFallsTo(BankBalance.EMPTY, at(9), BankBalance.EMPTY, utc))
    }
}

class BonusPoolTest {
    private val utc = ZoneId.of("UTC")
    private fun at(h: Int, min: Int = 0): Instant = LocalDateTime.of(2026, 1, 5, h, min).atZone(utc).toInstant()
    private fun pools(earned: Int, bonus: Int) =
        Balance(BankBalance.of(earned.minutes), BankBalance.of(bonus.minutes))

    @Test
    fun `bonus never earns`() {
        val result = advance(pools(0, 10), at(0), at(0).plusSeconds(24 * 3600), false, utc)
        assertEquals(BankBalance.of(20.minutes), result.earned)
        assertEquals(BankBalance.of(10.minutes), result.bonus)
    }

    @Test
    fun `play spends earned time before bonus`() {
        val spent = advance(pools(5, 10), at(23), at(23, 8), true, utc)
        assertEquals(pools(0, 7), spent)
        val onlyEarned = advance(pools(30, 10), at(23), at(23, 10), true, utc)
        assertEquals(pools(20, 10), onlyEarned)
    }

    @Test
    fun `with no earned time the window earning offsets the bonus spend`() {
        // 10 min of bonus is 28_800_000 units; 10 min in the window costs 47 units/ms net.
        val result = advance(pools(0, 10), at(10), at(10, 10), true, utc)
        assertEquals(Balance(BankBalance.EMPTY, BankBalance(28_800_000 - 47 * 600_000L)), result)
    }

    @Test
    fun `the total behaves exactly like a single pool when under both caps`() {
        val rnd = Random(11)
        repeat(300) {
            val from = at(0).plusSeconds(rnd.nextLong(0, 3 * 24 * 3600))
            val to = from.plusSeconds(rnd.nextLong(0, 2 * 24 * 3600))
            val earned = rnd.nextInt(0, 30)
            val bonus = rnd.nextInt(0, 30)
            val two = advance(pools(earned, bonus), from, to, true, utc)
            val one = advance(BankBalance.of(((earned + bonus)).minutes), from, to, true, utc)
            assertEquals(one, two.total)
        }
    }

    @Test
    fun `the fall to empty counts both pools`() {
        val t = balanceFallsTo(pools(5, 5), at(23), BankBalance.EMPTY, utc)
        assertEquals(at(23, 10), t)
        assertEquals(at(23, 5), balanceFallsTo(pools(5, 5), at(23), BankBalance.of(5.minutes), utc))
    }

    @Test
    fun `splitting an interval anywhere gives the same result with bonus`() {
        val rnd = Random(3)
        repeat(300) {
            val a = at(0).toEpochMilli() + rnd.nextLong(0, 5L * 24 * 3600 * 1000)
            val c = a + rnd.nextLong(1, 3L * 24 * 3600 * 1000)
            val b = rnd.nextLong(a, c + 1)
            val playing = rnd.nextBoolean()
            val start = pools(rnd.nextInt(0, 61), rnd.nextInt(0, 61))
            val whole = advance(start, Instant.ofEpochMilli(a), Instant.ofEpochMilli(c), playing, utc)
            val mid = advance(start, Instant.ofEpochMilli(a), Instant.ofEpochMilli(b), playing, utc)
            val split = advance(mid, Instant.ofEpochMilli(b), Instant.ofEpochMilli(c), playing, utc)
            assertEquals("a=$a b=$b c=$c playing=$playing start=$start", whole, split)
        }
    }
}

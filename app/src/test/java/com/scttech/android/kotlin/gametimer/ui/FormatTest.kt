package com.scttech.android.kotlin.gametimer.ui

import androidx.compose.foundation.layout.Column
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneOffset
import androidx.compose.material3.Text

@RunWith(RobolectricTestRunner::class)
class FormatTest {
    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun `durations read naturally in hours and minutes`() {
        val cases = mapOf(
            15 to "15 minutes", 60 to "1 hour", 90 to "1 hour 30 minutes", 61 to "1 hour 1 minute",
            180 to "3 hours", 1440 to "24 hours", 1 to "1 minute",
        )
        composeRule.setContent {
            Column { cases.keys.forEach { Text(durationText(it)) } }
        }
        for (expected in cases.values) composeRule.onNodeWithText(expected).assertExists()
    }

    @Test
    fun `a pause ending today shows the time only, and another day adds the date`() {
        val today = LocalDate.of(2026, 1, 5)
        val sameDay = untilText(Instant.parse("2026-01-05T15:30:00Z"), ZoneOffset.UTC, today)
        val nextDay = untilText(Instant.parse("2026-01-06T15:30:00Z"), ZoneOffset.UTC, today)
        assertFalse(sameDay.contains("2026"))
        assertTrue(sameDay.contains("3:30"))
        assertTrue(nextDay.contains("2026"))
        assertTrue(nextDay.contains("3:30"))
        assertEquals(false, sameDay == nextDay)
    }
}

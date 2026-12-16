package com.scttech.android.kotlin.gametimer.ui.history

import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import com.scttech.android.kotlin.gametimer.domain.bank.BankBalance
import com.scttech.android.kotlin.gametimer.domain.bank.LedgerEntry
import com.scttech.android.kotlin.gametimer.domain.bank.LedgerType
import com.scttech.android.kotlin.gametimer.ui.theme.GameTimerTheme
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.time.Instant
import java.time.ZoneOffset
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds

@RunWith(RobolectricTestRunner::class)
class HistoryScreenTest {
    @get:Rule
    val composeRule = createComposeRule()

    private fun entry(id: Long, type: LedgerType, delta: Long, after: Int, note: String? = null, played: Long? = null) =
        LedgerEntry(
            id = id, childId = 1, at = Instant.parse("2026-01-05T23:00:00Z"), type = type, deltaUnits = delta,
            balanceAfter = BankBalance.of(after.minutes), playedMillis = played, note = note,
        )

    private fun show(state: HistoryUiState, onBack: () -> Unit = {}) {
        composeRule.setContent { GameTimerTheme { HistoryScreen(state, onBack, ZoneOffset.UTC) } }
    }

    @Test
    fun `an empty history says so`() {
        show(HistoryUiState(loaded = true, childName = "Sam"))
        composeRule.onNodeWithTag("history_empty").assertExists()
    }

    @Test
    fun `the title names the child`() {
        show(HistoryUiState(loaded = true, childName = "Sam"))
        composeRule.onNodeWithText("Sam: history").assertExists()
    }

    @Test
    fun `gains and losses are signed and show minutes and seconds`() {
        show(
            HistoryUiState(
                loaded = true,
                childName = "Sam",
                entries = listOf(
                    entry(2, LedgerType.Session, -BankBalance.of(12.minutes + 30.seconds).units, 18, played = 750_000),
                    entry(1, LedgerType.Bonus, BankBalance.of(10.minutes).units, 30, note = "Cleaned room"),
                ),
            ),
        )
        composeRule.onNodeWithTag("delta_2").assertTextContains("−12:30")
        composeRule.onNodeWithTag("delta_1").assertTextContains("+10:00")
        composeRule.onNodeWithText("Cleaned room").assertExists()
        composeRule.onNodeWithText("Played for 12:30").assertExists()
        composeRule.onNodeWithText("Balance after: 30:00").assertExists()
    }

    @Test
    fun `each kind of entry has its own label`() {
        val kinds = LedgerType.entries
        show(
            HistoryUiState(
                loaded = true, childName = "Sam",
                entries = kinds.mapIndexed { i, t -> entry(i + 1L, t, 0, 0) },
            ),
        )
        listOf("Starting balance", "Earned", "Played", "Adjusted", "Bonus", "Extended").forEach {
            composeRule.onNodeWithTag("history_list").performScrollToNode(hasText(it)) // the list is lazy
            composeRule.onNodeWithText(it).assertExists()
        }
    }

    @Test
    fun `back goes back`() {
        var backs = 0
        show(HistoryUiState(loaded = true, childName = "Sam")) { backs++ }
        composeRule.onNodeWithTag("history_back").performClick()
        assertEquals(1, backs)
    }

    @Test
    fun `a pause shows what it was and until when, with no change of time`() {
        val pause = entry(2, LedgerType.PauseEarning, 0, 12).copy(until = Instant.parse("2026-01-05T23:30:00Z"))
        val resume = entry(1, LedgerType.ResumeEarning, 0, 12)
        show(HistoryUiState(loaded = true, childName = "Sam", entries = listOf(pause, resume)))
        composeRule.onNodeWithText("Earning paused").assertExists()
        composeRule.onNodeWithText("Earning resumed").assertExists()
        composeRule.onNodeWithTag("until_2").assertTextContains("Until", substring = true)
        composeRule.onNodeWithTag("delta_2").assertDoesNotExist()
        composeRule.onNodeWithTag("delta_1").assertDoesNotExist()
        composeRule.onNodeWithTag("until_1").assertDoesNotExist()
    }
}

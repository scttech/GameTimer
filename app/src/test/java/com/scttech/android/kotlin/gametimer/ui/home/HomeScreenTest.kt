package com.scttech.android.kotlin.gametimer.ui.home

import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTextReplacement
import com.scttech.android.kotlin.gametimer.background.Readiness
import com.scttech.android.kotlin.gametimer.domain.bank.Balance
import com.scttech.android.kotlin.gametimer.domain.bank.BankBalance
import com.scttech.android.kotlin.gametimer.domain.bank.BankPool
import com.scttech.android.kotlin.gametimer.domain.bank.Child
import com.scttech.android.kotlin.gametimer.domain.device.Device
import com.scttech.android.kotlin.gametimer.domain.device.DeviceAction
import com.scttech.android.kotlin.gametimer.domain.device.DeviceFailure
import com.scttech.android.kotlin.gametimer.domain.device.DeviceIssue
import com.scttech.android.kotlin.gametimer.domain.session.ChildSummary
import com.scttech.android.kotlin.gametimer.domain.session.SessionPhase
import com.scttech.android.kotlin.gametimer.ui.theme.GameTimerTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.time.Instant
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds
import com.scttech.android.kotlin.gametimer.domain.device.TvStatus
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onLast

@RunWith(RobolectricTestRunner::class)
class HomeScreenTest {
    @get:Rule
    val composeRule = createComposeRule()

    private fun summary(id: Long, name: String, earned: Int, bonus: Int = 0) = ChildSummary(
        Child(id, name, BankBalance.EMPTY),
        Balance(BankBalance.of(earned.minutes), BankBalance.of(bonus.minutes)),
    )

    private fun show(state: HomeUiState, actions: HomeActions = HomeActions()) {
        composeRule.setContent { GameTimerTheme { HomeScreen(state, actions) } }
    }

    @Test
    fun `an empty home explains how to add a profile`() {
        show(HomeUiState(loaded = true))
        composeRule.onNodeWithTag("no_profiles").assertExists()
    }

    @Test
    fun `cards show both pools`() {
        show(HomeUiState(loaded = true, children = listOf(summary(1, "Sam", 30, 10), summary(2, "Kim", 1))))
        composeRule.onNodeWithText("Sam").assertExists()
        composeRule.onNodeWithTag("balance_1").assertExists()
        composeRule.onNodeWithText("30 minutes earned + 10 minutes bonus").assertExists()
        composeRule.onNodeWithText("1 minute earned").assertExists()
    }

    @Test
    fun `start is disabled with an empty bank`() {
        show(HomeUiState(loaded = true, children = listOf(summary(1, "Sam", 0), summary(2, "Kim", 20))))
        composeRule.onNodeWithTag("start_1").assertIsNotEnabled()
        composeRule.onNodeWithTag("start_2").assertIsEnabled()
    }

    @Test
    fun `start is disabled for everyone while a session is live`() {
        val session = SessionUi("Kim", SessionPhase.Running, 5.minutes, isFreePlay = false)
        show(HomeUiState(loaded = true, children = listOf(summary(1, "Sam", 20)), session = session))
        composeRule.onNodeWithTag("start_1").assertIsNotEnabled()
    }

    @Test
    fun `the start dialog offers only durations that fit, and free play`() {
        var started: Pair<Long, Int?>? = null
        show(
            HomeUiState(loaded = true, children = listOf(summary(1, "Sam", 20))),
            HomeActions(onStart = { id, minutes -> started = id to minutes }),
        )
        composeRule.onNodeWithTag("start_1").performClick()
        composeRule.onNodeWithTag("preset_15").assertExists()
        composeRule.onNodeWithTag("preset_30").assertDoesNotExist()
        composeRule.onNodeWithTag("preset_15").performClick()
        assertEquals(1L to 15, started)

        composeRule.onNodeWithTag("start_1").performClick()
        composeRule.onNodeWithTag("free_play").performClick()
        assertEquals(1L to null, started)
    }

    @Test
    fun `the session panel shows the countdown and the controls`() {
        var stopped = false
        var extended = 0
        val session = SessionUi("Sam", SessionPhase.FirstWarning, 4.minutes + 5.seconds, isFreePlay = false)
        show(
            HomeUiState(loaded = true, children = listOf(summary(1, "Sam", 20)), session = session),
            HomeActions(onStop = { stopped = true }, onExtend = { extended = it }),
        )
        composeRule.onNodeWithTag("countdown").assertExists()
        composeRule.onNodeWithText("4:05").assertExists()
        composeRule.onNodeWithTag("stop").performClick()
        composeRule.onNodeWithTag("extend").performClick()
        assertEquals(true, stopped)
        assertEquals(5, extended)
    }

    @Test
    fun `a locked session offers release and re-apply`() {
        var released = false
        var reapplied = false
        val session = SessionUi("Sam", SessionPhase.Expired, 0.seconds, isFreePlay = true)
        show(
            HomeUiState(loaded = true, children = listOf(summary(1, "Sam", 0)), session = session),
            HomeActions(onReleaseLockout = { released = true }, onReapplyLockout = { reapplied = true }),
        )
        composeRule.onNodeWithText("Time is up").assertExists()
        composeRule.onNodeWithTag("stop").assertDoesNotExist()
        composeRule.onNodeWithTag("release").performClick()
        composeRule.onNodeWithTag("reapply").performClick()
        assertEquals(true, released)
        assertEquals(true, reapplied)
    }

    @Test
    fun `adding a profile passes the name and starting balance`() {
        var added: Pair<String, Int>? = null
        show(HomeUiState(loaded = true), HomeActions(onAddChild = { name, minutes -> added = name to minutes }))
        composeRule.onNodeWithTag("add_child").performClick()
        composeRule.onNodeWithTag("profile_confirm").assertIsNotEnabled() // a name is required
        composeRule.onNodeWithTag("profile_name").performTextInput("Sam")
        composeRule.onNodeWithTag("starting_plus").performClick()
        composeRule.onNodeWithTag("starting_plus").performClick()
        composeRule.onNodeWithTag("profile_confirm").performClick()
        assertEquals("Sam" to 10, added)
    }

    @Test
    fun `adjusting can target the bonus pool with a negative amount and a note`() {
        var call: List<Any>? = null
        show(
            HomeUiState(loaded = true, children = listOf(summary(1, "Sam", 20))),
            HomeActions(onAdjust = { id, minutes, pool, note -> call = listOf(id, minutes, pool, note) }),
        )
        composeRule.onNodeWithTag("adjust_1").performClick()
        composeRule.onNodeWithTag("pool_bonus").performClick()
        composeRule.onNodeWithTag("amount_minus").performClick() // 5 -> 0
        composeRule.onNodeWithTag("adjust_confirm").assertIsNotEnabled() // zero is not an adjustment
        composeRule.onNodeWithTag("amount_minus").performClick() // 0 -> -5
        composeRule.onNodeWithTag("note").performTextInput("chores")
        composeRule.onNodeWithTag("adjust_confirm").performClick()
        assertEquals(listOf(1L, -5, BankPool.Bonus, "chores"), call)
    }

    @Test
    fun `renaming and deleting go through the dialogs`() {
        var renamed: Pair<Long, String>? = null
        var deleted: Long? = null
        show(
            HomeUiState(loaded = true, children = listOf(summary(1, "Sam", 20))),
            HomeActions(onRenameChild = { id, name -> renamed = id to name }, onDeleteChild = { deleted = it }),
        )
        composeRule.onNodeWithTag("rename_1").performClick()
        composeRule.onNodeWithTag("profile_name").performTextReplacement("Samy")
        composeRule.onNodeWithTag("profile_confirm").performClick()
        assertEquals(1L to "Samy", renamed)

        composeRule.onNodeWithTag("delete_1").performClick()
        composeRule.onNodeWithTag("delete_confirm").performClick()
        assertEquals(1L, deleted)
    }

    @Test
    fun `device problems are shown and can be dismissed`() {
        var dismissed = false
        val issue = DeviceIssue(Device.Tv, DeviceAction.Lock, Instant.EPOCH, DeviceFailure.Unreachable, "unreachable")
        show(
            HomeUiState(loaded = true, issues = listOf(issue)),
            HomeActions(onDismissIssues = { dismissed = true }),
        )
        composeRule.onNodeWithTag("issue_Lock").assertExists()
        composeRule.onNodeWithTag("issue_reason_Lock").assertExists()
        composeRule.onNodeWithTag("dismiss_issues").performClick()
        assertEquals(true, dismissed)
    }

    @Test
    fun `nothing is flagged when the phone allows everything`() {
        show(HomeUiState(loaded = true))
        composeRule.onNodeWithTag("not_ready").assertDoesNotExist()
    }

    @Test
    fun `blocked notifications are flagged first and the banner opens settings`() {
        var opened = 0
        show(
            HomeUiState(loaded = true, readiness = Readiness(notificationsAllowed = false, batteryUnrestricted = false)),
            HomeActions(onOpenSettings = { opened++ }),
        )
        composeRule.onNodeWithText("Notifications are off", substring = true).assertExists()
        composeRule.onNodeWithText("Fix").performClick()
        assertEquals(1, opened)
    }

    @Test
    fun `battery optimization alone is flagged`() {
        show(HomeUiState(loaded = true, readiness = Readiness(notificationsAllowed = true, batteryUnrestricted = false)))
        composeRule.onNodeWithText("Battery optimization", substring = true).assertExists()
    }

    @Test
    fun `a card has a history button`() {
        var opened = -1L
        show(HomeUiState(loaded = true, children = listOf(summary(7, "Sam", 30))), HomeActions(onOpenHistory = { opened = it }))
        composeRule.onNodeWithTag("history_7").performClick()
        assertEquals(7L, opened)
    }

    @Test
    fun `a locked session with the power cut ahead says when the plug will be cut`() {
        val session = SessionUi("Sam", SessionPhase.Expired, 0.seconds, isFreePlay = false, powerCutIn = 2.minutes + 5.seconds)
        show(HomeUiState(loaded = true, session = session))
        composeRule.onNodeWithTag("power_cut_in").assertTextContains("2:05", substring = true)
    }

    @Test
    fun `no power cut line when it is off or already done`() {
        show(HomeUiState(loaded = true, session = SessionUi("Sam", SessionPhase.Expired, 0.seconds, isFreePlay = false)))
        composeRule.onNodeWithTag("power_cut_in").assertDoesNotExist()
    }

    private fun paused(id: Long, name: String, until: Instant) =
        summary(id, name, 20).copy(earningPausedUntil = until)

    @Test
    fun `adjusting can go a minute at a time`() {
        var call: List<Any>? = null
        show(
            HomeUiState(loaded = true, children = listOf(summary(1, "Sam", 20))),
            HomeActions(onAdjust = { id, minutes, pool, note -> call = listOf(id, minutes, pool, note) }),
        )
        composeRule.onNodeWithTag("adjust_1").performClick()
        composeRule.onNodeWithTag("step_1").performClick()
        composeRule.onNodeWithTag("amount_plus").performClick() // 5 -> 6
        composeRule.onNodeWithTag("amount_plus").performClick() // 7
        composeRule.onNodeWithTag("adjust_confirm").performClick()
        assertEquals(listOf(1L, 7, BankPool.Earned, ""), call)
    }

    @Test
    fun `the step can be 15 minutes too, and changing it keeps the amount`() {
        var call: List<Any>? = null
        show(
            HomeUiState(loaded = true, children = listOf(summary(1, "Sam", 20))),
            HomeActions(onAdjust = { id, minutes, pool, note -> call = listOf(id, minutes, pool, note) }),
        )
        composeRule.onNodeWithTag("adjust_1").performClick()
        composeRule.onNodeWithTag("step_15").performClick()
        composeRule.onNodeWithTag("amount_plus").performClick() // 5 -> 20
        composeRule.onNodeWithTag("step_1").performClick()
        composeRule.onNodeWithTag("amount_minus").performClick() // 20 -> 19
        composeRule.onNodeWithTag("adjust_confirm").performClick()
        assertEquals(listOf(1L, 19, BankPool.Earned, ""), call)
    }

    @Test
    fun `a card shows when earning is paused and not otherwise`() {
        show(HomeUiState(loaded = true, children = listOf(summary(1, "Sam", 20), paused(2, "Kim", Instant.parse("2026-01-05T15:30:00Z")))))
        composeRule.onNodeWithTag("paused_1").assertDoesNotExist()
        composeRule.onNodeWithTag("paused_2").assertExists()
        composeRule.onNodeWithTag("pause_1").assertTextContains("Pause earning")
        composeRule.onNodeWithTag("pause_2").assertTextContains("Earning paused")
    }

    @Test
    fun `pausing defaults to an hour and can be set with a preset or the stepper`() {
        var call: Pair<Long, Int>? = null
        show(
            HomeUiState(loaded = true, children = listOf(summary(1, "Sam", 20))),
            HomeActions(onPauseEarning = { id, minutes -> call = id to minutes }),
        )
        composeRule.onNodeWithTag("pause_1").performClick()
        composeRule.onNodeWithTag("pause_confirm").performClick()
        assertEquals(1L to 60, call)

        composeRule.onNodeWithTag("pause_1").performClick()
        composeRule.onNodeWithTag("pause_preset_1440").performClick()
        composeRule.onNodeWithTag("pause_length_minus").performClick() // a day less 15 minutes
        composeRule.onNodeWithTag("pause_confirm").performClick()
        assertEquals(1L to 1425, call)
    }

    @Test
    fun `a pause cannot be set shorter than one step`() {
        var call: Pair<Long, Int>? = null
        show(
            HomeUiState(loaded = true, children = listOf(summary(1, "Sam", 20))),
            HomeActions(onPauseEarning = { id, minutes -> call = id to minutes }),
        )
        composeRule.onNodeWithTag("pause_1").performClick()
        composeRule.onNodeWithTag("pause_preset_30").performClick()
        repeat(4) { composeRule.onNodeWithTag("pause_length_minus").performClick() }
        composeRule.onNodeWithTag("pause_confirm").performClick()
        assertEquals(1L to 15, call)
    }

    @Test
    fun `while paused the dialog offers to end the pause now`() {
        var resumed: Long? = null
        show(
            HomeUiState(loaded = true, children = listOf(paused(1, "Sam", Instant.parse("2026-01-05T15:30:00Z")))),
            HomeActions(onResumeEarning = { resumed = it }),
        )
        composeRule.onNodeWithTag("pause_1").performClick()
        composeRule.onNodeWithTag("pause_current").assertExists()
        composeRule.onNodeWithTag("pause_resume").performClick()
        assertEquals(1L, resumed)
    }

    @Test
    fun `with no pause the dialog does not offer to end one`() {
        show(HomeUiState(loaded = true, children = listOf(summary(1, "Sam", 20))))
        composeRule.onNodeWithTag("pause_1").performClick()
        composeRule.onNodeWithTag("pause_resume").assertDoesNotExist()
        composeRule.onNodeWithTag("pause_current").assertDoesNotExist()
    }

    @Test
    fun `starting with a lost pairing warns and offers to pair`() {
        var checks = 0
        var paired = false
        show(
            HomeUiState(
                loaded = true,
                children = listOf(summary(1, "Sam", 20)),
                tv = TvStatus.Problem(DeviceFailure.NotPaired),
            ),
            HomeActions(onCheckTv = { checks++ }, onPairTv = { paired = true }),
        )
        composeRule.onNodeWithTag("tv_banner").assertExists()
        composeRule.onNodeWithTag("start_1").performClick()
        assertEquals(1, checks)
        composeRule.onNodeWithTag("free_play").assertIsEnabled()
        composeRule.onAllNodesWithTag("tv_pair_now").onLast().performClick()
        assertTrue(paired)
    }

    @Test
    fun `starting waits while the TV is being checked`() {
        show(HomeUiState(loaded = true, children = listOf(summary(1, "Sam", 20)), tv = TvStatus.Checking))
        composeRule.onNodeWithTag("start_1").performClick()
        composeRule.onNodeWithTag("preset_15").assertIsNotEnabled()
        composeRule.onNodeWithTag("free_play").assertIsNotEnabled()
    }

    @Test
    fun `a TV that is off is reported when starting but not on the home screen`() {
        show(
            HomeUiState(
                loaded = true,
                children = listOf(summary(1, "Sam", 20)),
                tv = TvStatus.Problem(DeviceFailure.Unreachable),
            ),
        )
        composeRule.onNodeWithTag("tv_banner").assertDoesNotExist()
        composeRule.onNodeWithTag("start_1").performClick()
        composeRule.onNodeWithTag("tv_status").assertExists()
    }
}

package com.scttech.android.kotlin.gametimer.ui.home

import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import com.scttech.android.kotlin.gametimer.TestWorld
import com.scttech.android.kotlin.gametimer.at
import com.scttech.android.kotlin.gametimer.domain.device.HdmiInput
import com.scttech.android.kotlin.gametimer.ui.theme.GameTimerTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** The real screen, ViewModel, domain and storage logic, driven like a parent would, with fake devices. */
@RunWith(RobolectricTestRunner::class)
class AppFlowTest {
    @get:Rule
    val composeRule = createComposeRule()

    /** Waits for [condition], letting the main looper (where the ViewModel's coroutines run) idle first. */
    private fun waitUntilTrue(condition: () -> Boolean) = composeRule.waitUntil(5_000) {
        composeRule.waitForIdle()
        condition()
    }

    private fun waitFor(tag: String) = waitUntilTrue { composeRule.onAllNodesWithTagCount(tag) > 0 }

    private fun hasText(text: String, substring: Boolean = false) =
        runCatching { composeRule.onNodeWithText(text, substring = substring).assertExists() }.isSuccess

    private fun androidx.compose.ui.test.junit4.ComposeContentTestRule.onAllNodesWithTagCount(tag: String) =
        onAllNodes(androidx.compose.ui.test.hasTestTag(tag)).fetchSemanticsNodes().size

    @Test
    fun `add a profile, play, extend, stop, adjust`() {
        val world = TestWorld(at(23))
        val viewModel = world.newViewModel()
        composeRule.setContent { GameTimerTheme { HomeRoute(onOpenSettings = {}, onOpenHistory = {}, viewModel = viewModel) } }

        // Create "Sam" with a 20 minute starting balance.
        composeRule.onNodeWithTag("add_child").performClick()
        composeRule.onNodeWithTag("profile_name").performTextInput("Sam")
        repeat(4) { composeRule.onNodeWithTag("starting_plus").performClick() }
        composeRule.onNodeWithTag("profile_confirm").performClick()
        waitFor("child_1")
        composeRule.onNodeWithText("20 minutes earned").assertExists()

        // Start a 10 minute session.
        composeRule.onNodeWithTag("start_1").performClick()
        composeRule.onNodeWithTag("preset_10").performClick()
        waitFor("session_panel")
        composeRule.onNodeWithText("10:00").assertExists()
        assertTrue(world.devices.plug.on.value)

        // Extend by 5 minutes: the bonus pool grows.
        composeRule.onNodeWithTag("extend").performClick()
        waitFor("balance_1")
        waitUntilTrue { hasText("20 minutes earned + 5 minutes bonus") }

        // Stop. The panel goes away.
        composeRule.onNodeWithTag("stop").performClick()
        waitUntilTrue { composeRule.onAllNodesWithTagCount("session_panel") == 0 }

        // Grant 10 minutes of bonus.
        composeRule.onNodeWithTag("adjust_1").performClick()
        composeRule.onNodeWithTag("pool_bonus").performClick()
        composeRule.onNodeWithTag("amount_plus").performClick()
        composeRule.onNodeWithTag("adjust_confirm").performClick()
        waitUntilTrue { hasText("minutes bonus", substring = true) }
        assertEquals(HdmiInput(2), world.devices.tv.state.value.input)
        assertFalse(world.devices.tv.state.value.muted)
    }
}

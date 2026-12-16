package com.scttech.android.kotlin.gametimer

import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import dagger.hilt.android.testing.HiltAndroidRule
import dagger.hilt.android.testing.HiltAndroidTest
import dagger.hilt.android.testing.HiltTestApplication
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** Moving between screens in the real activity. */
@HiltAndroidTest
@RunWith(RobolectricTestRunner::class)
@Config(application = HiltTestApplication::class)
class NavigationTest {
    @get:Rule(order = 0)
    val hiltRule = HiltAndroidRule(this)

    @get:Rule(order = 1)
    val composeRule = createAndroidComposeRule<MainActivity>()

    private fun waitFor(tag: String) = composeRule.waitUntil(5_000) {
        composeRule.waitForIdle()
        composeRule.onAllNodes(hasTestTag(tag)).fetchSemanticsNodes().size == 1
    }

    private fun click(tag: String) {
        waitFor(tag)
        composeRule.onNodeWithTag(tag).performClick()
    }

    private fun systemBack() = composeRule.runOnUiThread {
        composeRule.activity.onBackPressedDispatcher.onBackPressed()
    }

    @Test
    fun `the back arrow and system back both leave settings`() {
        click("open_settings")
        click("settings_back")
        click("open_settings")
        waitFor("settings_back")
        systemBack()
        waitFor("open_settings")
    }

    @Test
    fun `history opens for a profile, survives recreation and goes back`() {
        click("add_child")
        composeRule.onNodeWithTag("profile_name").performTextInput("Sam")
        click("profile_confirm")
        click("history_1")
        waitFor("history_back")

        composeRule.activityRule.scenario.recreate()

        click("history_back")
        waitFor("open_settings")
    }
}

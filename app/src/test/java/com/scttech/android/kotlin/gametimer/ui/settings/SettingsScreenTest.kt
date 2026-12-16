package com.scttech.android.kotlin.gametimer.ui.settings

import androidx.compose.runtime.setValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.getValue
import androidx.activity.compose.LocalOnBackPressedDispatcherOwner
import androidx.activity.OnBackPressedDispatcher
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTextReplacement
import com.scttech.android.kotlin.gametimer.domain.device.HdmiInput
import com.scttech.android.kotlin.gametimer.domain.device.webos.DiscoveredTv
import com.scttech.android.kotlin.gametimer.domain.settings.AppSettings
import com.scttech.android.kotlin.gametimer.domain.settings.PlugProtocol
import com.scttech.android.kotlin.gametimer.domain.settings.TvConnectionMode
import com.scttech.android.kotlin.gametimer.background.Readiness
import com.scttech.android.kotlin.gametimer.domain.device.DeviceFailure
import com.scttech.android.kotlin.gametimer.domain.settings.TvSettings
import com.scttech.android.kotlin.gametimer.domain.settings.WarningStyle
import kotlin.time.Duration.Companion.seconds
import com.scttech.android.kotlin.gametimer.ui.theme.GameTimerTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import kotlin.time.Duration.Companion.minutes

@RunWith(RobolectricTestRunner::class)
class SettingsScreenTest {
    @get:Rule
    val composeRule = createComposeRule()

    /** Shows the screen and applies every requested change to [current], like the real store would. */
    private fun show(initial: AppSettings = AppSettings()): () -> AppSettings {
        var current = initial
        composeRule.setContent {
            GameTimerTheme { SettingsScreen(current, { transform -> current = transform(current) }, onBack = {}) }
        }
        return { current }
    }

    @Test
    fun `the caps step in five minute increments`() {
        val settings = show()
        composeRule.onNodeWithTag("cap_plus").performScrollTo().performClick()
        assertEquals(65.minutes, settings().rules.cap)
        composeRule.onNodeWithTag("bonus_cap_minus").performScrollTo().performClick()
        assertEquals(55.minutes, settings().rules.bonusCap)
    }

    @Test
    fun `the power cut is off by default and can be turned on`() {
        val settings = show()
        assertEquals(false, settings().session.powerCut.enabled)
        composeRule.onNodeWithTag("power_delay_plus").assertIsNotEnabled()
        composeRule.onNodeWithTag("power_cut_switch").performScrollTo().performClick()
        assertTrue(settings().session.powerCut.enabled)
    }

    @Test
    fun `the inputs default to HDMI 2 for the PS4 and HDMI 3 for the lockout and cannot clash`() {
        val settings = show()
        assertEquals(HdmiInput(2), settings().tv.ps4Input)
        assertEquals(HdmiInput(3), settings().tv.lockoutInput)
        composeRule.onNodeWithTag("ps4_input_3").assertIsNotEnabled()
        composeRule.onNodeWithTag("lockout_input_2").assertIsNotEnabled()
        composeRule.onNodeWithTag("lockout_input_4").performScrollTo().performClick()
        assertEquals(HdmiInput(4), settings().tv.lockoutInput)
        composeRule.onNodeWithTag("ps4_input_1").performScrollTo().performClick()
        assertEquals(HdmiInput(1), settings().tv.ps4Input)
    }

    @Test
    fun `the TV and plug connection details are configurable`() {
        val settings = show()
        composeRule.onNodeWithTag("tv_host").performScrollTo().performTextReplacement("192.168.1.50")
        composeRule.onNodeWithTag("tv_connection_1").performScrollTo().performClick()
        composeRule.onNodeWithTag("plug_host").performScrollTo().performTextReplacement("192.168.1.60")
        composeRule.onNodeWithTag("plug_protocol_2").performScrollTo().performClick()
        assertEquals("192.168.1.50", settings().tv.host)
        assertEquals(TvConnectionMode.Secure, settings().tv.connection)
        assertEquals("192.168.1.60", settings().plug.host)
        assertEquals(PlugProtocol.Klap, settings().plug.protocol)
    }

    @Test
    fun `the plug address defaults to this household's plug and can be edited`() {
        val settings = show()
        assertEquals("192.168.4.61", settings().plug.host)
        composeRule.onNodeWithTag("plug_host").performScrollTo().performTextReplacement("192.168.4.99")
        assertEquals("192.168.4.99", settings().plug.host)
    }

    @Test
    fun `saving a login needs both fields and passes them on`() {
        var saved: Pair<String, String>? = null
        composeRule.setContent {
            GameTimerTheme {
                SettingsScreen(AppSettings(), {}, {}, onSaveLogin = { user, pass -> saved = user to pass })
            }
        }
        composeRule.onNodeWithTag("account_save").performScrollTo().assertIsNotEnabled()
        composeRule.onNodeWithTag("account_email").performScrollTo().performTextInput("parent@example.com")
        composeRule.onNodeWithTag("account_save").performScrollTo().assertIsNotEnabled()
        composeRule.onNodeWithTag("account_password").performScrollTo().performTextInput("s3cret")
        composeRule.onNodeWithTag("account_save").performScrollTo().assertIsEnabled().performClick()
        assertEquals("parent@example.com" to "s3cret", saved)
    }

    @Test
    fun `a saved login shows the email but never the password, and can be removed`() {
        var removed = false
        composeRule.setContent {
            GameTimerTheme {
                SettingsScreen(AppSettings(), {}, {}, savedUsername = "parent@example.com", onClearLogin = { removed = true })
            }
        }
        composeRule.onNodeWithTag("account_saved").performScrollTo().assertExists()
        composeRule.onNodeWithText("s3cret", substring = true).assertDoesNotExist()
        composeRule.onNodeWithTag("account_clear").performScrollTo().performClick()
        assertTrue(removed)
    }

    @Test
    fun `the connection test shows what happened`() {
        var tested = 0
        var state: PlugTestState = PlugTestState.Idle
        composeRule.setContent {
            GameTimerTheme { SettingsScreen(AppSettings(), {}, {}, plugTest = state, onTestPlug = { tested++ }) }
        }
        composeRule.onNodeWithTag("plug_test").performScrollTo().performClick()
        assertEquals(1, tested)
        composeRule.onNodeWithTag("plug_test_result").assertDoesNotExist()
    }

    @Test
    fun `a failed test explains the reason`() {
        composeRule.setContent {
            GameTimerTheme {
                SettingsScreen(AppSettings(), {}, {}, plugTest = PlugTestState.Failed(DeviceFailure.AuthFailed))
            }
        }
        composeRule.onNodeWithTag("plug_test_result").performScrollTo().assertExists()
        composeRule.onNodeWithText("check the TP-Link account", substring = true, ignoreCase = true).assertExists()
    }

    @Test
    fun `the TV pairing status follows the paired address`() {
        var paired: String? = null
        composeRule.setContent {
            GameTimerTheme { SettingsScreen(AppSettings(tv = TvSettings(host = "10.0.0.9")), {}, {}, pairedTvHost = paired) }
        }
        composeRule.onNodeWithText("Not paired yet.").performScrollTo().assertExists()
        composeRule.onNodeWithTag("tv_forget").assertDoesNotExist()
    }

    @Test
    fun `a paired TV shows it and offers to forget it`() {
        var forgotten = false
        composeRule.setContent {
            GameTimerTheme {
                SettingsScreen(
                    AppSettings(tv = TvSettings(host = "10.0.0.9")), {}, {},
                    pairedTvHost = "10.0.0.9", onForgetTv = { forgotten = true },
                )
            }
        }
        composeRule.onNodeWithText("Paired with this TV.").performScrollTo().assertExists()
        composeRule.onNodeWithTag("tv_forget").performScrollTo().performClick()
        assertTrue(forgotten)
    }

    @Test
    fun `a pairing for a different address does not count as paired`() {
        composeRule.setContent {
            GameTimerTheme {
                SettingsScreen(AppSettings(tv = TvSettings(host = "10.0.0.10")), {}, {}, pairedTvHost = "10.0.0.9")
            }
        }
        composeRule.onNodeWithText("Not paired yet.").performScrollTo().assertExists()
    }

    @Test
    fun `pairing asks the viewer to approve on the TV and cannot be pressed twice`() {
        var presses = 0
        composeRule.setContent {
            GameTimerTheme {
                SettingsScreen(AppSettings(), {}, {}, tvPair = TvPairState.AwaitingApproval, onPairTv = { presses++ })
            }
        }
        composeRule.onNodeWithTag("tv_pair_result").performScrollTo().assertTextContains("approve the prompt", substring = true)
        composeRule.onNodeWithTag("tv_pair").performScrollTo().assertIsNotEnabled()
        assertEquals(0, presses)
    }

    @Test
    fun `pressing pair calls back`() {
        var presses = 0
        composeRule.setContent { GameTimerTheme { SettingsScreen(AppSettings(), {}, {}, onPairTv = { presses++ }) } }
        composeRule.onNodeWithTag("tv_pair").performScrollTo().performClick()
        assertEquals(1, presses)
    }

    @Test
    fun `a failed pairing explains the reason`() {
        composeRule.setContent {
            GameTimerTheme {
                SettingsScreen(AppSettings(), {}, {}, tvPair = TvPairState.Failed(DeviceFailure.CertificateChanged))
            }
        }
        composeRule.onNodeWithText("certificate changed", substring = true, ignoreCase = true).performScrollTo().assertExists()
    }

    @Test
    fun `finding a TV shows each one found and lets the parent use it`() {
        var used: DiscoveredTv? = null
        composeRule.setContent {
            GameTimerTheme {
                SettingsScreen(
                    AppSettings(), {}, {},
                    tvSearch = TvSearchState.Done(listOf(DiscoveredTv("192.168.4.77", "WebOS/4.1.0 UPnP/1.0"))),
                    onUseTv = { used = it },
                )
            }
        }
        composeRule.onNodeWithTag("tv_found_192.168.4.77").performScrollTo().performClick()
        assertEquals("192.168.4.77", used?.host)
    }

    @Test
    fun `finding no TV explains what to check`() {
        composeRule.setContent {
            GameTimerTheme { SettingsScreen(AppSettings(), {}, {}, tvSearch = TvSearchState.Done(emptyList())) }
        }
        composeRule.onNodeWithTag("tv_find_status").performScrollTo().assertTextContains("fully on", substring = true)
    }

    @Test
    fun `the find button searches and is disabled while searching`() {
        var finds = 0
        composeRule.setContent {
            GameTimerTheme { SettingsScreen(AppSettings(), {}, {}, tvSearch = TvSearchState.Searching, onFindTv = { finds++ }) }
        }
        composeRule.onNodeWithTag("tv_find").performScrollTo().assertIsNotEnabled()
        assertEquals(0, finds)
    }

    @Test
    fun `background settings that are fine show no buttons`() {
        composeRule.setContent { GameTimerTheme { SettingsScreen(AppSettings(), {}, {}) } }
        composeRule.onNodeWithTag("readiness_battery_status").performScrollTo().assertTextContains("Allowed", substring = true)
        composeRule.onNodeWithTag("readiness_notifications_action").assertDoesNotExist()
        composeRule.onNodeWithTag("readiness_battery_action").assertDoesNotExist()
    }

    @Test
    fun `missing background permissions are flagged and can be fixed from here`() {
        var notifications = 0
        var battery = 0
        composeRule.setContent {
            GameTimerTheme {
                SettingsScreen(
                    AppSettings(), {}, {},
                    readiness = Readiness(notificationsAllowed = false, batteryUnrestricted = false),
                    onAllowNotifications = { notifications++ },
                    onAllowBattery = { battery++ },
                )
            }
        }
        composeRule.onNodeWithTag("readiness_notifications_status").performScrollTo().assertTextContains("lockout may be late", substring = true)
        composeRule.onNodeWithTag("readiness_notifications_action").performScrollTo().performClick()
        composeRule.onNodeWithTag("readiness_battery_action").performScrollTo().performClick()
        assertEquals(1, notifications)
        assertEquals(1, battery)
    }

    @Test
    fun `warnings default to the centered message and the style can be changed`() {
        val settings = show()
        assertEquals(WarningStyle.Alert, settings().tv.warningStyle)
        composeRule.onNodeWithText("Both").performScrollTo().performClick()
        assertEquals(WarningStyle.Both, settings().tv.warningStyle)
        composeRule.onNodeWithText("Small notice").performScrollTo().performClick()
        assertEquals(WarningStyle.Toast, settings().tv.warningStyle)
    }

    @Test
    fun `how long the centered message stays can be changed, down to until OK is pressed`() {
        // Compose state, so the screen recomposes between clicks like it does with the real store.
        val state = androidx.compose.runtime.mutableStateOf(AppSettings())
        composeRule.setContent {
            GameTimerTheme { SettingsScreen(state.value, { transform -> state.value = transform(state.value) }, onBack = {}) }
        }
        assertEquals(30.seconds, state.value.tv.alertDuration)
        composeRule.onNodeWithTag("alert_duration_plus").performScrollTo().performClick()
        assertEquals(35.seconds, state.value.tv.alertDuration)
        repeat(7) { composeRule.onNodeWithTag("alert_duration_minus").performScrollTo().performClick() }
        assertEquals(kotlin.time.Duration.ZERO, state.value.tv.alertDuration)
        composeRule.onNodeWithText("Until OK is pressed").performScrollTo().assertExists()
        composeRule.onNodeWithTag("alert_duration_minus").performScrollTo().performClick() // cannot go below zero
        assertEquals(kotlin.time.Duration.ZERO, state.value.tv.alertDuration)
    }

    @Test
    fun `the test warning button asks for a warning to be sent`() {
        var sent = 0
        composeRule.setContent { GameTimerTheme { SettingsScreen(AppSettings(), {}, {}, onSendTestWarning = { sent++ }) } }
        composeRule.onNodeWithTag("tv_test_warning").performScrollTo().performClick()
        assertEquals(1, sent)
    }

    @Test
    fun `after a test warning the screen says what to look for on the TV`() {
        composeRule.setContent {
            GameTimerTheme { SettingsScreen(AppSettings(), {}, {}, tvTest = TvTestState.WarningSent) }
        }
        composeRule.onNodeWithTag("tv_test_result").performScrollTo().assertTextContains("centered message", substring = true)
    }

    @Test
    fun `the TV test says which input is showing`() {
        composeRule.setContent {
            GameTimerTheme {
                SettingsScreen(AppSettings(), {}, {}, tvTest = TvTestState.Success(HdmiInput(2)))
            }
        }
        composeRule.onNodeWithText("showing HDMI 2", substring = true).performScrollTo().assertExists()
    }

    @Test
    fun `the TV test explains when the TV is not paired`() {
        composeRule.setContent {
            GameTimerTheme { SettingsScreen(AppSettings(), {}, {}, tvTest = TvTestState.Failed(DeviceFailure.NotPaired)) }
        }
        composeRule.onNodeWithText("has not approved this app", substring = true).performScrollTo().assertExists()
    }

    @Test
    fun `a successful test says the relay state and that nothing changed`() {
        composeRule.setContent {
            GameTimerTheme { SettingsScreen(AppSettings(), {}, {}, plugTest = PlugTestState.Success(on = true)) }
        }
        composeRule.onNodeWithText("Nothing was changed", substring = true).performScrollTo().assertExists()
    }

    @Test
    fun `leaving during a pairing asks first, by arrow or system back`() {
        var left = 0
        var dispatcher: OnBackPressedDispatcher? = null
        composeRule.setContent {
            dispatcher = LocalOnBackPressedDispatcherOwner.current?.onBackPressedDispatcher
            GameTimerTheme { SettingsScreen(AppSettings(), {}, { left++ }, tvPair = TvPairState.AwaitingApproval) }
        }

        composeRule.onNodeWithTag("settings_back").performClick()
        composeRule.onNodeWithTag("pair_stay").performClick()
        composeRule.onNodeWithTag("pair_stay").assertDoesNotExist()
        composeRule.runOnUiThread { dispatcher!!.onBackPressed() }
        assertEquals(0, left)
        composeRule.onNodeWithTag("pair_leave").performClick()
        assertEquals(1, left)
    }

    @Test
    fun `the warning closes when the pairing finishes`() {
        var pair by mutableStateOf<TvPairState>(TvPairState.Connecting)
        var left = 0
        composeRule.setContent { GameTimerTheme { SettingsScreen(AppSettings(), {}, { left++ }, tvPair = pair) } }
        composeRule.onNodeWithTag("settings_back").performClick()

        pair = TvPairState.Idle

        composeRule.onNodeWithTag("pair_leave").assertDoesNotExist()
        composeRule.onNodeWithTag("settings_back").performClick()
        assertEquals(1, left)
    }
}

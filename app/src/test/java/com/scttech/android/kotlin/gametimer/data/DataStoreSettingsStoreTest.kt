package com.scttech.android.kotlin.gametimer.data

import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import com.scttech.android.kotlin.gametimer.domain.bank.BankRules
import com.scttech.android.kotlin.gametimer.domain.device.HdmiInput
import com.scttech.android.kotlin.gametimer.domain.session.PowerCutPolicy
import com.scttech.android.kotlin.gametimer.domain.settings.AppSettings
import com.scttech.android.kotlin.gametimer.domain.settings.PlugProtocol
import com.scttech.android.kotlin.gametimer.domain.settings.PlugSettings
import com.scttech.android.kotlin.gametimer.domain.settings.TvConnectionMode
import com.scttech.android.kotlin.gametimer.domain.settings.TvSettings
import com.scttech.android.kotlin.gametimer.domain.settings.WarningStyle
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.time.LocalTime
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds

@OptIn(ExperimentalCoroutinesApi::class)
class DataStoreSettingsStoreTest {
    @get:Rule
    val folder = TemporaryFolder()

    private fun TestScope.newStore(file: File = folder.newFile("settings.preferences_pb").also { it.delete() }) =
        PreferenceDataStoreFactory.create(scope = backgroundScope, produceFile = { file }).let {
            it to DataStoreSettingsStore(it)
        }

    @Test
    fun `an empty store gives the defaults`() = runTest(UnconfinedTestDispatcher()) {
        val (_, store) = newStore()
        assertEquals(AppSettings(), store.current())
    }

    @Test
    fun `every setting round trips`() = runTest(UnconfinedTestDispatcher()) {
        val (_, store) = newStore()
        val changed = AppSettings(
            rules = BankRules(
                cap = 90.minutes,
                bonusCap = 20.minutes,
                windowStart = LocalTime.of(7, 30),
                windowEnd = LocalTime.of(21, 15),
            ),
            session = AppSettings().session.copy(powerCut = PowerCutPolicy(true, 7.minutes)),
            tv = TvSettings(
                HdmiInput(4), HdmiInput(1), "192.168.1.50", TvConnectionMode.Secure,
                warningStyle = WarningStyle.Both, alertDuration = 45.seconds,
            ),
            plug = PlugSettings("192.168.1.60", PlugProtocol.Klap),
        )
        store.update { changed }
        assertEquals(changed, store.current())
    }

    @Test
    fun `the plug defaults to this household's address, real, and auto-detected`() = runTest(UnconfinedTestDispatcher()) {
        val (_, store) = newStore()
        val plug = store.current().plug
        assertEquals("192.168.4.61", plug.host)
        assertEquals(PlugProtocol.Auto, plug.protocol)
    }

    @Test
    fun `warnings default to a centered message that goes away by itself after 30 seconds`() = runTest(UnconfinedTestDispatcher()) {
        val (_, store) = newStore()
        assertEquals(WarningStyle.Alert, store.current().tv.warningStyle)
        assertEquals(30.seconds, store.current().tv.alertDuration)
    }

    @Test
    fun `an alert that stays until OK is pressed is kept as zero`() = runTest(UnconfinedTestDispatcher()) {
        val (_, store) = newStore()
        store.update { it.copy(tv = it.tv.copy(alertDuration = kotlin.time.Duration.ZERO)) }
        assertEquals(kotlin.time.Duration.ZERO, store.current().tv.alertDuration)
    }

    @Test
    fun `update transforms the stored value`() = runTest(UnconfinedTestDispatcher()) {
        val (_, store) = newStore()
        store.update { it.copy(tv = it.tv.copy(host = "tv.local")) }
        store.update { it.copy(plug = it.plug.copy(host = "plug.local")) }
        val result = store.current()
        assertEquals("tv.local", result.tv.host)
        assertEquals("plug.local", result.plug.host)
    }

    @Test
    fun `an unknown stored enum falls back to the default`() = runTest(UnconfinedTestDispatcher()) {
        val (dataStore, store) = newStore()
        dataStore.edit { it[stringPreferencesKey("tv_connection")] = "SomethingFromTheFuture" }
        assertEquals(TvConnectionMode.Auto, store.current().tv.connection)
    }
}

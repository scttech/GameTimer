package com.scttech.android.kotlin.gametimer.data

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import com.scttech.android.kotlin.gametimer.domain.bank.BankRules
import com.scttech.android.kotlin.gametimer.domain.device.HdmiInput
import com.scttech.android.kotlin.gametimer.domain.session.PowerCutPolicy
import com.scttech.android.kotlin.gametimer.domain.session.SessionSettings
import com.scttech.android.kotlin.gametimer.domain.settings.AppSettings
import com.scttech.android.kotlin.gametimer.domain.settings.PlugProtocol
import com.scttech.android.kotlin.gametimer.domain.settings.PlugSettings
import com.scttech.android.kotlin.gametimer.domain.settings.SettingsStore
import com.scttech.android.kotlin.gametimer.domain.settings.TvConnectionMode
import com.scttech.android.kotlin.gametimer.domain.settings.TvSettings
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import java.time.LocalTime
import kotlin.time.Duration.Companion.milliseconds

/** Settings in Preferences DataStore. Missing keys fall back to the defaults in [AppSettings]. */
class DataStoreSettingsStore(private val dataStore: DataStore<Preferences>) : SettingsStore {
    override val flow: Flow<AppSettings> = dataStore.data.map { it.toSettings() }

    override suspend fun update(transform: (AppSettings) -> AppSettings) {
        dataStore.edit { prefs -> prefs.write(transform(prefs.toSettings())) }
    }

    private object Keys {
        val capMs = longPreferencesKey("cap_ms")
        val bonusCapMs = longPreferencesKey("bonus_cap_ms")
        val windowStartMinute = intPreferencesKey("window_start_minute")
        val windowEndMinute = intPreferencesKey("window_end_minute")
        val powerCutEnabled = booleanPreferencesKey("power_cut_enabled")
        val powerCutDelayMs = longPreferencesKey("power_cut_delay_ms")
        val lockoutInput = intPreferencesKey("lockout_input")
        val ps4Input = intPreferencesKey("ps4_input")
        val tvHost = stringPreferencesKey("tv_host")
        val tvDeviceId = stringPreferencesKey("tv_device_id")
        val tvConnection = stringPreferencesKey("tv_connection")
        val tvWarningStyle = stringPreferencesKey("tv_warning_style")
        val tvAlertMs = longPreferencesKey("tv_alert_ms")
        val plugHost = stringPreferencesKey("plug_host")
        val plugProtocol = stringPreferencesKey("plug_protocol")
    }

    private fun Preferences.toSettings(): AppSettings {
        val defaults = AppSettings()
        val rules = BankRules(
            cap = this[Keys.capMs]?.milliseconds ?: defaults.rules.cap,
            bonusCap = this[Keys.bonusCapMs]?.milliseconds ?: defaults.rules.bonusCap,
            windowStart = this[Keys.windowStartMinute]?.let { LocalTime.ofSecondOfDay(it * 60L) }
                ?: defaults.rules.windowStart,
            windowEnd = this[Keys.windowEndMinute]?.let { LocalTime.ofSecondOfDay(it * 60L) }
                ?: defaults.rules.windowEnd,
        )
        val session = defaults.session.copy(
            powerCut = PowerCutPolicy(
                enabled = this[Keys.powerCutEnabled] ?: defaults.session.powerCut.enabled,
                delay = this[Keys.powerCutDelayMs]?.milliseconds ?: defaults.session.powerCut.delay,
            ),
        )
        val tv = TvSettings(
            lockoutInput = this[Keys.lockoutInput]?.let(::HdmiInput) ?: defaults.tv.lockoutInput,
            ps4Input = this[Keys.ps4Input]?.let(::HdmiInput) ?: defaults.tv.ps4Input,
            host = this[Keys.tvHost] ?: defaults.tv.host,
            deviceId = this[Keys.tvDeviceId] ?: defaults.tv.deviceId,
            connection = enumOrDefault(this[Keys.tvConnection], defaults.tv.connection),
            warningStyle = enumOrDefault(this[Keys.tvWarningStyle], defaults.tv.warningStyle),
            alertDuration = this[Keys.tvAlertMs]?.milliseconds ?: defaults.tv.alertDuration,
        )
        val plug = PlugSettings(
            host = this[Keys.plugHost] ?: defaults.plug.host,
            protocol = enumOrDefault(this[Keys.plugProtocol], defaults.plug.protocol),
        )
        return AppSettings(rules, session, tv, plug)
    }

    private fun androidx.datastore.preferences.core.MutablePreferences.write(settings: AppSettings) {
        this[Keys.capMs] = settings.rules.cap.inWholeMilliseconds
        this[Keys.bonusCapMs] = settings.rules.bonusCap.inWholeMilliseconds
        this[Keys.windowStartMinute] = settings.rules.windowStart.toSecondOfDay() / 60
        this[Keys.windowEndMinute] = settings.rules.windowEnd.toSecondOfDay() / 60
        this[Keys.powerCutEnabled] = settings.session.powerCut.enabled
        this[Keys.powerCutDelayMs] = settings.session.powerCut.delay.inWholeMilliseconds
        this[Keys.lockoutInput] = settings.tv.lockoutInput.port
        this[Keys.ps4Input] = settings.tv.ps4Input.port
        this[Keys.tvHost] = settings.tv.host
        this[Keys.tvDeviceId] = settings.tv.deviceId
        this[Keys.tvConnection] = settings.tv.connection.name
        this[Keys.tvWarningStyle] = settings.tv.warningStyle.name
        this[Keys.tvAlertMs] = settings.tv.alertDuration.inWholeMilliseconds
        this[Keys.plugHost] = settings.plug.host
        this[Keys.plugProtocol] = settings.plug.protocol.name
    }

    private inline fun <reified E : Enum<E>> enumOrDefault(name: String?, default: E): E =
        enumValues<E>().firstOrNull { it.name == name } ?: default
}

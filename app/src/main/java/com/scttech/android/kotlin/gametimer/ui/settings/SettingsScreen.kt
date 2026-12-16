package com.scttech.android.kotlin.gametimer.ui.settings

import android.Manifest
import android.content.Intent
import android.provider.Settings
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.scttech.android.kotlin.gametimer.R
import com.scttech.android.kotlin.gametimer.ui.BackButton
import com.scttech.android.kotlin.gametimer.background.Readiness
import com.scttech.android.kotlin.gametimer.domain.bank.BankRules
import com.scttech.android.kotlin.gametimer.domain.device.HdmiInput
import com.scttech.android.kotlin.gametimer.domain.device.webos.DiscoveredTv
import com.scttech.android.kotlin.gametimer.domain.session.PowerCutPolicy
import com.scttech.android.kotlin.gametimer.domain.settings.AppSettings
import com.scttech.android.kotlin.gametimer.domain.settings.PlugProtocol
import com.scttech.android.kotlin.gametimer.domain.settings.TvConnectionMode
import com.scttech.android.kotlin.gametimer.domain.settings.WarningStyle
import com.scttech.android.kotlin.gametimer.ui.Stepper
import com.scttech.android.kotlin.gametimer.ui.messageRes
import com.scttech.android.kotlin.gametimer.ui.minutesText
import kotlin.time.Duration
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds

private const val STEP_MINUTES = 5
private const val MAX_CAP_MINUTES = 240
private const val MAX_DELAY_MINUTES = 60
private val ALERT_STEP = 5.seconds
private val MAX_ALERT = 120.seconds

@Composable
fun SettingsRoute(onBack: () -> Unit, viewModel: SettingsViewModel = hiltViewModel()) {
    val settings by viewModel.settings.collectAsStateWithLifecycle()
    val savedUsername by viewModel.savedUsername.collectAsStateWithLifecycle()
    val plugTest by viewModel.plugTest.collectAsStateWithLifecycle()
    val pairedTvHost by viewModel.pairedTvHost.collectAsStateWithLifecycle()
    val tvPair by viewModel.tvPair.collectAsStateWithLifecycle()
    val tvTest by viewModel.tvTest.collectAsStateWithLifecycle()
    val tvSearch by viewModel.tvSearch.collectAsStateWithLifecycle()
    val readiness by viewModel.readiness.collectAsStateWithLifecycle()
    val context = LocalContext.current
    // Coming back from the system's own screens, re-read what the phone now allows.
    LifecycleResumeEffect(Unit) {
        viewModel.refreshReadiness()
        onPauseOrDispose {}
    }
    // Android stops showing the permission dialog after it has been refused twice, so a refusal takes the parent
    // to the app's notification settings, where it can still be turned on.
    val notificationPermission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (!granted) {
            context.startActivity(
                Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName),
            )
        }
        viewModel.refreshReadiness()
    }
    SettingsScreen(
        settings = settings,
        onChange = viewModel::update,
        onBack = onBack,
        savedUsername = savedUsername,
        plugTest = plugTest,
        onSaveLogin = viewModel::saveLogin,
        onClearLogin = viewModel::clearLogin,
        onTestPlug = viewModel::testPlug,
        pairedTvHost = pairedTvHost,
        tvPair = tvPair,
        tvTest = tvTest,
        onPairTv = viewModel::pairTv,
        onForgetTv = viewModel::forgetTv,
        onTestTv = viewModel::testTv,
        tvSearch = tvSearch,
        onFindTv = viewModel::findTv,
        onUseTv = viewModel::useTv,
        onSendTestWarning = viewModel::sendTestWarning,
        readiness = readiness,
        onAllowNotifications = { notificationPermission.launch(Manifest.permission.POST_NOTIFICATIONS) },
        onAllowBattery = {
            // The system's own list, where the parent picks this app and sets it to "Don't optimize". (Asking for the
            // exemption directly is restricted by Play policy, and this works the same on a sideloaded app.)
            context.startActivity(Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS))
        },
    )
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SettingsScreen(
    settings: AppSettings?,
    onChange: ((AppSettings) -> AppSettings) -> Unit,
    onBack: () -> Unit,
    savedUsername: String? = null,
    plugTest: PlugTestState = PlugTestState.Idle,
    onSaveLogin: (username: String, password: String) -> Unit = { _, _ -> },
    onClearLogin: () -> Unit = {},
    onTestPlug: () -> Unit = {},
    pairedTvHost: String? = null,
    tvPair: TvPairState = TvPairState.Idle,
    tvTest: TvTestState = TvTestState.Idle,
    onPairTv: () -> Unit = {},
    onForgetTv: () -> Unit = {},
    onTestTv: () -> Unit = {},
    tvSearch: TvSearchState = TvSearchState.Idle,
    onFindTv: () -> Unit = {},
    onUseTv: (DiscoveredTv) -> Unit = {},
    onSendTestWarning: () -> Unit = {},
    readiness: Readiness = Readiness(notificationsAllowed = true, batteryUnrestricted = true),
    onAllowNotifications: () -> Unit = {},
    onAllowBattery: () -> Unit = {},
) {
    // Leaving the screen cancels a pairing that is still running, so check first.
    val pairing = tvPair is TvPairState.Connecting || tvPair is TvPairState.AwaitingApproval
    var confirmLeave by rememberSaveable { mutableStateOf(false) }
    // Once the pairing has finished there is nothing left to warn about.
    if (!pairing) confirmLeave = false
    val leave = { if (pairing) confirmLeave = true else onBack() }
    BackHandler(enabled = pairing) { confirmLeave = true }
    if (confirmLeave) {
        AlertDialog(
            onDismissRequest = { confirmLeave = false },
            title = { Text(stringResource(R.string.tv_pair_leave_title)) },
            text = { Text(stringResource(R.string.tv_pair_leave_body)) },
            confirmButton = {
                Button(onClick = { confirmLeave = false }, modifier = Modifier.testTag("pair_stay")) {
                    Text(stringResource(R.string.tv_pair_stay))
                }
            },
            dismissButton = {
                TextButton(onClick = onBack, modifier = Modifier.testTag("pair_leave")) {
                    Text(stringResource(R.string.tv_pair_leave))
                }
            },
        )
    }
    Scaffold(
        modifier = Modifier.fillMaxSize(),
        topBar = {
            TopAppBar(
                title = { Text(stringResource(R.string.settings_title)) },
                navigationIcon = {
                    BackButton(onClick = leave, modifier = Modifier.testTag("settings_back"))
                },
            )
        },
    ) { padding ->
        if (settings == null) return@Scaffold
        Column(
            modifier = Modifier.padding(padding).padding(horizontal = 16.dp).verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Section(stringResource(R.string.section_bank))
            val rules = settings.rules
            Stepper(
                label = stringResource(R.string.setting_cap),
                valueText = minutesText(rules.cap.inWholeMinutes),
                onDecrease = { onChange { it.withRules(rules.copy(cap = (rules.cap - STEP_MINUTES.minutes).coerceAtLeast(STEP_MINUTES.minutes))) } },
                onIncrease = { onChange { it.withRules(rules.copy(cap = (rules.cap + STEP_MINUTES.minutes).coerceAtMost(MAX_CAP_MINUTES.minutes))) } },
                tag = "cap",
            )
            Stepper(
                label = stringResource(R.string.setting_bonus_cap),
                valueText = minutesText(rules.bonusCap.inWholeMinutes),
                onDecrease = { onChange { it.withRules(rules.copy(bonusCap = (rules.bonusCap - STEP_MINUTES.minutes).coerceAtLeast(0.minutes))) } },
                onIncrease = { onChange { it.withRules(rules.copy(bonusCap = (rules.bonusCap + STEP_MINUTES.minutes).coerceAtMost(MAX_CAP_MINUTES.minutes))) } },
                tag = "bonus_cap",
            )

            Section(stringResource(R.string.section_power_cut))
            val powerCut = settings.session.powerCut
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(stringResource(R.string.setting_power_cut))
                Switch(
                    checked = powerCut.enabled,
                    onCheckedChange = { enabled -> onChange { it.withPowerCut(powerCut.copy(enabled = enabled)) } },
                    modifier = Modifier.testTag("power_cut_switch"),
                )
            }
            Text(stringResource(R.string.power_cut_warning), style = MaterialTheme.typography.bodySmall)
            Stepper(
                label = stringResource(R.string.setting_power_cut_delay),
                valueText = minutesText(powerCut.delay.inWholeMinutes),
                onDecrease = { onChange { it.withPowerCut(powerCut.copy(delay = (powerCut.delay - 1.minutes).coerceAtLeast(0.minutes))) } },
                onIncrease = { onChange { it.withPowerCut(powerCut.copy(delay = (powerCut.delay + 1.minutes).coerceAtMost(MAX_DELAY_MINUTES.minutes))) } },
                tag = "power_delay",
                decreaseEnabled = powerCut.enabled,
                increaseEnabled = powerCut.enabled,
            )

            Section(stringResource(R.string.section_tv))
            HostField(
                label = stringResource(R.string.setting_tv_host),
                initial = settings.tv.host,
                tag = "tv_host",
                onChange = { host -> onChange { it.copy(tv = it.tv.copy(host = host, deviceId = "")) } },
            )
            TvSearchSection(tvSearch, onFindTv, onUseTv)
            ChoiceRow(
                label = stringResource(R.string.setting_tv_connection),
                options = TvConnectionMode.entries,
                selected = settings.tv.connection,
                name = { stringResource(it.labelRes()) },
                tag = "tv_connection",
                onSelect = { mode -> onChange { it.copy(tv = it.tv.copy(connection = mode)) } },
            )
            TvPairingSection(
                paired = pairedTvHost != null && pairedTvHost == settings.tv.host.trim(),
                pair = tvPair,
                test = tvTest,
                onPair = onPairTv,
                onForget = onForgetTv,
                onTest = onTestTv,
            )
            InputRow(
                label = stringResource(R.string.setting_ps4_input),
                selected = settings.tv.ps4Input,
                disabled = settings.tv.lockoutInput,
                tag = "ps4_input",
                onSelect = { input -> onChange { it.copy(tv = it.tv.copy(ps4Input = input)) } },
            )
            InputRow(
                label = stringResource(R.string.setting_lockout_input),
                selected = settings.tv.lockoutInput,
                disabled = settings.tv.ps4Input,
                tag = "lockout_input",
                onSelect = { input -> onChange { it.copy(tv = it.tv.copy(lockoutInput = input)) } },
            )

            Text(stringResource(R.string.section_warning), style = MaterialTheme.typography.titleSmall)
            ChoiceRow(
                label = stringResource(R.string.setting_warning_style),
                options = WarningStyle.entries,
                selected = settings.tv.warningStyle,
                name = { stringResource(it.labelRes()) },
                tag = "warning_style",
                onSelect = { style -> onChange { it.copy(tv = it.tv.copy(warningStyle = style)) } },
            )
            val stay = settings.tv.alertDuration
            Stepper(
                label = stringResource(R.string.setting_alert_duration),
                valueText = if (stay.inWholeSeconds == 0L) {
                    stringResource(R.string.alert_until_ok)
                } else {
                    pluralStringResource(R.plurals.seconds, stay.inWholeSeconds.toInt(), stay.inWholeSeconds.toInt())
                },
                onDecrease = { onChange { it.copy(tv = it.tv.copy(alertDuration = (stay - ALERT_STEP).coerceAtLeast(Duration.ZERO))) } },
                onIncrease = { onChange { it.copy(tv = it.tv.copy(alertDuration = (stay + ALERT_STEP).coerceAtMost(MAX_ALERT))) } },
                tag = "alert_duration",
                decreaseEnabled = settings.tv.warningStyle != WarningStyle.Toast,
                increaseEnabled = settings.tv.warningStyle != WarningStyle.Toast,
            )
            Text(stringResource(R.string.warning_test_hint), style = MaterialTheme.typography.bodySmall)
            OutlinedButton(onClick = onSendTestWarning, modifier = Modifier.testTag("tv_test_warning")) {
                Text(stringResource(R.string.tv_test_warning))
            }

            Section(stringResource(R.string.section_background))
            ReadinessSection(readiness, onAllowNotifications, onAllowBattery)

            Section(stringResource(R.string.section_plug))
            HostField(
                label = stringResource(R.string.setting_plug_host),
                initial = settings.plug.host,
                tag = "plug_host",
                onChange = { host -> onChange { it.copy(plug = it.plug.copy(host = host)) } },
            )
            ChoiceRow(
                label = stringResource(R.string.setting_plug_protocol),
                options = PlugProtocol.entries,
                selected = settings.plug.protocol,
                name = { stringResource(it.labelRes()) },
                tag = "plug_protocol",
                onSelect = { protocol -> onChange { it.copy(plug = it.plug.copy(protocol = protocol)) } },
            )
            AccountSection(savedUsername, onSaveLogin, onClearLogin)
            PlugTestSection(plugTest, onTestPlug)
        }
    }
}

private fun AppSettings.withRules(rules: BankRules) = copy(rules = rules)

private fun AppSettings.withPowerCut(policy: PowerCutPolicy) = copy(session = session.copy(powerCut = policy))

private fun WarningStyle.labelRes() = when (this) {
    WarningStyle.Toast -> R.string.warning_toast
    WarningStyle.Alert -> R.string.warning_alert
    WarningStyle.Both -> R.string.warning_both
}

private fun TvConnectionMode.labelRes() = when (this) {
    TvConnectionMode.Auto -> R.string.connection_auto
    TvConnectionMode.Secure -> R.string.connection_secure
    TvConnectionMode.Plain -> R.string.connection_plain
}

private fun PlugProtocol.labelRes() = when (this) {
    PlugProtocol.Auto -> R.string.protocol_auto
    PlugProtocol.Legacy -> R.string.protocol_legacy
    PlugProtocol.Klap -> R.string.protocol_klap
}

@Composable
private fun Section(title: String) {
    Text(title, style = MaterialTheme.typography.titleMedium, modifier = Modifier.padding(top = 12.dp))
}

/** Keeps its own text so the cursor does not jump while the saved value round-trips through the store. */
@Composable
private fun HostField(label: String, initial: String, tag: String, onChange: (String) -> Unit) {
    var text by remember { mutableStateOf(initial) }
    OutlinedTextField(
        value = text,
        onValueChange = {
            text = it
            onChange(it.trim())
        },
        label = { Text(label) },
        singleLine = true,
        modifier = Modifier.fillMaxWidth().testTag(tag),
    )
}

@Composable
private fun <T> ChoiceRow(
    label: String,
    options: List<T>,
    selected: T,
    name: @Composable (T) -> String,
    tag: String,
    onSelect: (T) -> Unit,
) {
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text(label)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            options.forEachIndexed { index, option ->
                FilterChip(
                    selected = option == selected,
                    onClick = { onSelect(option) },
                    label = { Text(name(option)) },
                    modifier = Modifier.testTag("${tag}_$index"),
                )
            }
        }
    }
}

@Composable
private fun InputRow(label: String, selected: HdmiInput, disabled: HdmiInput, tag: String, onSelect: (HdmiInput) -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text(label)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            (1..4).map(::HdmiInput).forEach { input ->
                FilterChip(
                    selected = input == selected,
                    onClick = { onSelect(input) },
                    enabled = input != disabled,
                    label = { Text(stringResource(R.string.hdmi_port, input.port)) },
                    modifier = Modifier.testTag("${tag}_${input.port}"),
                )
            }
        }
    }
}

/** The TP-Link account the plug is registered to. The password is write-only: it is never shown again. */
@Composable
private fun AccountSection(savedUsername: String?, onSave: (String, String) -> Unit, onClear: () -> Unit) {
    Text(stringResource(R.string.account_title), style = MaterialTheme.typography.titleSmall)
    Text(stringResource(R.string.account_hint), style = MaterialTheme.typography.bodySmall)
    var email by remember(savedUsername) { mutableStateOf(savedUsername.orEmpty()) }
    var password by remember(savedUsername) { mutableStateOf("") }
    OutlinedTextField(
        value = email,
        onValueChange = { email = it },
        label = { Text(stringResource(R.string.account_email)) },
        singleLine = true,
        modifier = Modifier.fillMaxWidth().testTag("account_email"),
    )
    OutlinedTextField(
        value = password,
        onValueChange = { password = it },
        label = { Text(stringResource(R.string.account_password)) },
        singleLine = true,
        visualTransformation = PasswordVisualTransformation(),
        modifier = Modifier.fillMaxWidth().testTag("account_password"),
    )
    if (savedUsername != null) {
        Text(stringResource(R.string.account_saved, savedUsername), modifier = Modifier.testTag("account_saved"))
    }
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Button(
            onClick = { onSave(email, password) },
            enabled = email.isNotBlank() && password.isNotEmpty(),
            modifier = Modifier.testTag("account_save"),
        ) { Text(stringResource(R.string.save)) }
        if (savedUsername != null) {
            OutlinedButton(onClick = onClear, modifier = Modifier.testTag("account_clear")) {
                Text(stringResource(R.string.account_remove))
            }
        }
    }
}

@Composable
private fun PlugTestSection(state: PlugTestState, onTest: () -> Unit) {
    OutlinedButton(
        onClick = onTest,
        enabled = state != PlugTestState.Testing,
        modifier = Modifier.testTag("plug_test"),
    ) { Text(stringResource(R.string.plug_test)) }
    val result = when (state) {
        PlugTestState.Idle -> null
        PlugTestState.Testing -> stringResource(R.string.plug_test_running)
        is PlugTestState.Success ->
            stringResource(if (state.on) R.string.plug_test_on else R.string.plug_test_off)
        is PlugTestState.Failed -> stringResource(R.string.plug_test_failed, stringResource(state.reason.messageRes()))
    }
    if (result != null) Text(result, modifier = Modifier.testTag("plug_test_result"))
}

@Composable
private fun TvPairingSection(
    paired: Boolean,
    pair: TvPairState,
    test: TvTestState,
    onPair: () -> Unit,
    onForget: () -> Unit,
    onTest: () -> Unit,
) {
    Text(stringResource(R.string.tv_pairing_title), style = MaterialTheme.typography.titleSmall)
    Text(stringResource(R.string.tv_pairing_hint), style = MaterialTheme.typography.bodySmall)
    Text(
        stringResource(if (paired) R.string.tv_paired else R.string.tv_not_paired),
        modifier = Modifier.testTag("tv_pair_status"),
    )
    val busy = pair is TvPairState.Connecting || pair is TvPairState.AwaitingApproval
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Button(onClick = onPair, enabled = !busy, modifier = Modifier.testTag("tv_pair")) {
            Text(stringResource(R.string.tv_pair))
        }
        if (paired) {
            OutlinedButton(onClick = onForget, enabled = !busy, modifier = Modifier.testTag("tv_forget")) {
                Text(stringResource(R.string.tv_forget))
            }
        }
    }
    val pairText = when (pair) {
        TvPairState.Idle -> null
        TvPairState.Connecting -> stringResource(R.string.tv_pair_connecting)
        TvPairState.AwaitingApproval -> stringResource(R.string.tv_pair_waiting)
        is TvPairState.Failed -> stringResource(R.string.tv_pair_failed, stringResource(pair.reason.messageRes()))
    }
    if (pairText != null) Text(pairText, modifier = Modifier.testTag("tv_pair_result"))

    OutlinedButton(
        onClick = onTest,
        enabled = test != TvTestState.Testing,
        modifier = Modifier.testTag("tv_test"),
    ) { Text(stringResource(R.string.tv_test)) }
    val testText = when (test) {
        TvTestState.Idle -> null
        TvTestState.Testing -> stringResource(R.string.tv_test_running)
        is TvTestState.Success ->
            if (test.input != null) stringResource(R.string.tv_test_input, test.input.port) else stringResource(R.string.tv_test_other)
        TvTestState.WarningSent -> stringResource(R.string.tv_warning_sent)
        is TvTestState.Failed -> stringResource(R.string.tv_test_failed, stringResource(test.reason.messageRes()))
    }
    if (testText != null) Text(testText, modifier = Modifier.testTag("tv_test_result"))
}

@Composable
private fun TvSearchSection(state: TvSearchState, onFind: () -> Unit, onUse: (DiscoveredTv) -> Unit) {
    OutlinedButton(
        onClick = onFind,
        enabled = state != TvSearchState.Searching,
        modifier = Modifier.testTag("tv_find"),
    ) { Text(stringResource(R.string.tv_find)) }
    when (state) {
        TvSearchState.Idle -> Unit
        TvSearchState.Searching -> Text(stringResource(R.string.tv_find_searching), modifier = Modifier.testTag("tv_find_status"))
        is TvSearchState.Done ->
            if (state.found.isEmpty()) {
                Text(stringResource(R.string.tv_find_none), modifier = Modifier.testTag("tv_find_status"))
            } else {
                Text(stringResource(R.string.tv_find_found), modifier = Modifier.testTag("tv_find_status"))
                state.found.forEach { tv ->
                    OutlinedButton(onClick = { onUse(tv) }, modifier = Modifier.testTag("tv_found_${tv.host}")) {
                        val server = tv.server?.let { stringResource(R.string.tv_find_server, it) }
                        Text(listOfNotNull(stringResource(R.string.tv_find_use, tv.host), server).joinToString(" "))
                    }
                }
            }
    }
}

/** What the phone allows in the background. The lockout is only as reliable as these two. */
@Composable
private fun ReadinessSection(readiness: Readiness, onAllowNotifications: () -> Unit, onAllowBattery: () -> Unit) {
    Text(stringResource(R.string.background_hint), style = MaterialTheme.typography.bodySmall)
    ReadinessRow(
        label = stringResource(R.string.background_notifications),
        ok = readiness.notificationsAllowed,
        onAction = onAllowNotifications,
        tag = "readiness_notifications",
    )
    ReadinessRow(
        label = stringResource(R.string.background_battery),
        ok = readiness.batteryUnrestricted,
        onAction = onAllowBattery,
        tag = "readiness_battery",
    )
}

@Composable
private fun ReadinessRow(label: String, ok: Boolean, onAction: () -> Unit, tag: String) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(label)
            Text(
                stringResource(if (ok) R.string.background_ok else R.string.background_needs_attention),
                style = MaterialTheme.typography.bodySmall,
                modifier = Modifier.testTag("${tag}_status"),
            )
        }
        if (!ok) {
            OutlinedButton(onClick = onAction, modifier = Modifier.testTag("${tag}_action")) {
                Text(stringResource(R.string.background_allow))
            }
        }
    }
}

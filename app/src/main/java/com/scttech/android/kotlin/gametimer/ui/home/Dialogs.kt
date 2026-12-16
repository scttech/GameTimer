package com.scttech.android.kotlin.gametimer.ui.home

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.scttech.android.kotlin.gametimer.R
import com.scttech.android.kotlin.gametimer.domain.device.TvStatus
import com.scttech.android.kotlin.gametimer.domain.bank.BankPool
import com.scttech.android.kotlin.gametimer.ui.Stepper
import com.scttech.android.kotlin.gametimer.ui.durationText
import com.scttech.android.kotlin.gametimer.ui.minutesText
import com.scttech.android.kotlin.gametimer.ui.untilText
import java.time.Instant

private val StartPresets = listOf(5, 10, 15, 30, 45, 60)
private const val STEP_MINUTES = 5
private val AdjustSteps = listOf(1, 5, 15)
private val PausePresets = listOf(30, 60, 180, 1440)
private const val PAUSE_STEP_MINUTES = 15
private const val PAUSE_DEFAULT_MINUTES = 60
private const val PAUSE_MAX_MINUTES = 30 * 24 * 60
private const val MAX_STARTING_MINUTES = 240

@Composable
fun ProfileDialog(
    title: String,
    initialName: String,
    showStartingBalance: Boolean,
    onConfirm: (name: String, startingMinutes: Int) -> Unit,
    onDismiss: () -> Unit,
) {
    var name by rememberSaveable { mutableStateOf(initialName) }
    var minutes by rememberSaveable { mutableIntStateOf(0) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                OutlinedTextField(
                    value = name,
                    onValueChange = { name = it },
                    label = { Text(stringResource(R.string.profile_name)) },
                    singleLine = true,
                    modifier = Modifier.testTag("profile_name"),
                )
                if (showStartingBalance) {
                    Stepper(
                        label = stringResource(R.string.starting_balance),
                        valueText = minutesText(minutes.toLong()),
                        onDecrease = { minutes = (minutes - STEP_MINUTES).coerceAtLeast(0) },
                        onIncrease = { minutes = (minutes + STEP_MINUTES).coerceAtMost(MAX_STARTING_MINUTES) },
                        tag = "starting",
                    )
                }
            }
        },
        confirmButton = {
            Button(
                onClick = { onConfirm(name, minutes) },
                enabled = name.isNotBlank(),
                modifier = Modifier.testTag("profile_confirm"),
            ) { Text(stringResource(R.string.save)) }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.cancel)) } },
    )
}

@Composable
fun ConfirmDeleteDialog(name: String, onConfirm: () -> Unit, onDismiss: () -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.delete_profile_title, name)) },
        text = { Text(stringResource(R.string.delete_profile_body)) },
        confirmButton = {
            Button(onClick = onConfirm, modifier = Modifier.testTag("delete_confirm")) {
                Text(stringResource(R.string.delete))
            }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.cancel)) } },
    )
}

/** Pick a duration (warnings and a lockout when it ends) or free play (use whatever is in the bank). */
@Composable
fun StartDialog(
    name: String,
    availableMinutes: Int,
    onStart: (minutes: Int?) -> Unit,
    onDismiss: () -> Unit,
    tv: TvStatus = TvStatus.Unchecked,
    tvActions: TvActions = TvActions(),
) {
    // Wait for the answer, so a problem cannot turn up just after the session has started. A TV that fails the
    // check does not block play: the parent is told and decides.
    val canStart = !tv.isBusy
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.start_for, name)) },
        text = {
            Column(
                modifier = Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                TvNotice(tv, tvActions)
                Text(stringResource(R.string.start_hint, minutesText(availableMinutes.toLong())))
                StartPresets.filter { it <= availableMinutes }.forEach { minutes ->
                    OutlinedButton(onClick = { onStart(minutes) }, enabled = canStart, modifier = Modifier.testTag("preset_$minutes")) {
                        Text(minutesText(minutes.toLong()))
                    }
                }
                Button(onClick = { onStart(null) }, enabled = canStart, modifier = Modifier.testTag("free_play")) {
                    Text(stringResource(R.string.free_play))
                }
            }
        },
        confirmButton = {},
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.cancel)) } },
    )
}

@Composable
fun AdjustDialog(name: String, onApply: (minutes: Int, pool: BankPool, note: String) -> Unit, onDismiss: () -> Unit) {
    var minutes by rememberSaveable { mutableIntStateOf(STEP_MINUTES) }
    var step by rememberSaveable { mutableIntStateOf(STEP_MINUTES) }
    var pool by rememberSaveable { mutableStateOf(BankPool.Earned) }
    var note by rememberSaveable { mutableStateOf("") }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.adjust_for, name)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    FilterChip(
                        selected = pool == BankPool.Earned,
                        onClick = { pool = BankPool.Earned },
                        label = { Text(stringResource(R.string.pool_earned)) },
                        modifier = Modifier.testTag("pool_earned"),
                    )
                    FilterChip(
                        selected = pool == BankPool.Bonus,
                        onClick = { pool = BankPool.Bonus },
                        label = { Text(stringResource(R.string.pool_bonus)) },
                        modifier = Modifier.testTag("pool_bonus"),
                    )
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text(stringResource(R.string.adjust_step))
                    AdjustSteps.forEach { size ->
                        FilterChip(
                            selected = step == size,
                            onClick = { step = size },
                            label = { Text(stringResource(R.string.step_minutes, size)) },
                            modifier = Modifier.testTag("step_$size"),
                        )
                    }
                }
                Stepper(
                    label = stringResource(R.string.amount),
                    valueText = signedMinutes(minutes),
                    onDecrease = { minutes -= step },
                    onIncrease = { minutes += step },
                    tag = "amount",
                )
                OutlinedTextField(
                    value = note,
                    onValueChange = { note = it },
                    label = { Text(stringResource(R.string.note)) },
                    singleLine = true,
                    modifier = Modifier.testTag("note"),
                )
            }
        },
        confirmButton = {
            Button(
                onClick = { onApply(minutes, pool, note) },
                enabled = minutes != 0,
                modifier = Modifier.testTag("adjust_confirm"),
            ) { Text(stringResource(R.string.apply)) }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.cancel)) } },
    )
}

/**
 * Stops [name] earning for a while, for example as a consequence for behaviour. If earning is already paused
 * ([pausedUntil]), the parent can end the pause now or set a new length (which replaces it).
 */
@Composable
fun PauseDialog(
    name: String,
    pausedUntil: Instant?,
    onPause: (minutes: Int) -> Unit,
    onResume: () -> Unit,
    onDismiss: () -> Unit,
) {
    var minutes by rememberSaveable { mutableIntStateOf(PAUSE_DEFAULT_MINUTES) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.pause_for, name)) },
        text = {
            // Scrolls when the screen is too short for the whole column, as in landscape.
            Column(
                modifier = Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                if (pausedUntil != null) {
                    Text(
                        stringResource(R.string.pause_current, untilText(pausedUntil)),
                        modifier = Modifier.testTag("pause_current"),
                    )
                    OutlinedButton(onClick = onResume, modifier = Modifier.testTag("pause_resume")) {
                        Text(stringResource(R.string.resume_now))
                    }
                }
                Text(stringResource(R.string.pause_hint, name))
                Column {
                    PausePresets.forEach { preset ->
                        FilterChip(
                            selected = minutes == preset,
                            onClick = { minutes = preset },
                            label = { Text(durationText(preset)) },
                            modifier = Modifier.testTag("pause_preset_$preset"),
                        )
                    }
                }
                Stepper(
                    label = stringResource(R.string.pause_length),
                    valueText = durationText(minutes),
                    onDecrease = { minutes = (minutes - PAUSE_STEP_MINUTES).coerceAtLeast(PAUSE_STEP_MINUTES) },
                    onIncrease = { minutes = (minutes + PAUSE_STEP_MINUTES).coerceAtMost(PAUSE_MAX_MINUTES) },
                    tag = "pause_length",
                )
            }
        },
        confirmButton = {
            Button(onClick = { onPause(minutes) }, modifier = Modifier.testTag("pause_confirm")) {
                Text(stringResource(R.string.pause_apply))
            }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.cancel)) } },
    )
}

@Composable
private fun signedMinutes(minutes: Int): String =
    if (minutes > 0) stringResource(R.string.plus_minutes, minutes) else stringResource(R.string.minus_minutes, -minutes)

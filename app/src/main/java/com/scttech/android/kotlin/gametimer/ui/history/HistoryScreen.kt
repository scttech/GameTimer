package com.scttech.android.kotlin.gametimer.ui.history

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Card
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.scttech.android.kotlin.gametimer.R
import com.scttech.android.kotlin.gametimer.domain.bank.BankBalance
import com.scttech.android.kotlin.gametimer.domain.bank.LedgerEntry
import com.scttech.android.kotlin.gametimer.domain.bank.LedgerType
import com.scttech.android.kotlin.gametimer.ui.countdownText
import com.scttech.android.kotlin.gametimer.ui.untilText
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle
import kotlin.math.absoluteValue
import kotlin.time.Duration.Companion.milliseconds

@Composable
fun HistoryRoute(childId: Long, onBack: () -> Unit, viewModel: HistoryViewModel = hiltViewModel()) {
    LaunchedEffect(childId) { viewModel.load(childId) }
    val state by viewModel.state.collectAsStateWithLifecycle()
    HistoryScreen(state, onBack)
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun HistoryScreen(state: HistoryUiState, onBack: () -> Unit, zone: ZoneId = ZoneId.systemDefault()) {
    val formatter = DateTimeFormatter.ofLocalizedDateTime(FormatStyle.MEDIUM, FormatStyle.SHORT).withZone(zone)
    Scaffold(
        modifier = Modifier.fillMaxSize(),
        topBar = {
            TopAppBar(
                title = { Text(stringResource(R.string.history_title, state.childName.orEmpty())) },
                navigationIcon = {
                    TextButton(onClick = onBack, modifier = Modifier.testTag("history_back")) {
                        Text(stringResource(R.string.back))
                    }
                },
            )
        },
    ) { padding ->
        when {
            !state.loaded -> Unit
            state.entries.isEmpty() -> Text(
                stringResource(R.string.history_empty),
                modifier = Modifier.padding(padding).padding(16.dp).testTag("history_empty"),
            )
            else -> LazyColumn(
                modifier = Modifier.fillMaxSize().padding(padding).padding(horizontal = 16.dp).testTag("history_list"),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                items(state.entries, key = { it.id }) { entry -> EntryCard(entry, formatter.format(entry.at)) }
            }
        }
    }
}

@Composable
private fun EntryCard(entry: LedgerEntry, whenText: String) {
    Card(modifier = Modifier.fillMaxWidth().testTag("entry_${entry.id}")) {
        Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                Text(stringResource(entry.type.labelRes()), style = MaterialTheme.typography.titleSmall)
                if (entry.type != LedgerType.PauseEarning && entry.type != LedgerType.ResumeEarning) {
                    Text(deltaText(entry), modifier = Modifier.testTag("delta_${entry.id}"))
                }
            }
            Text(whenText, style = MaterialTheme.typography.bodySmall)
            entry.until?.let {
                Text(
                    stringResource(R.string.history_paused_until, untilText(it)),
                    style = MaterialTheme.typography.bodySmall,
                    modifier = Modifier.testTag("until_${entry.id}"),
                )
            }
            entry.playedMillis?.let {
                Text(
                    stringResource(R.string.history_played, countdownText(it.milliseconds)),
                    style = MaterialTheme.typography.bodySmall,
                )
            }
            entry.note?.takeIf { it.isNotBlank() }?.let { Text(it, style = MaterialTheme.typography.bodySmall) }
            Text(
                stringResource(R.string.history_balance_after, countdownText(entry.balanceAfter.duration)),
                style = MaterialTheme.typography.bodySmall,
            )
        }
    }
}

/** The change as plus or minus minutes and seconds, so a few minutes of earning does not read as zero. */
@Composable
private fun deltaText(entry: LedgerEntry): String {
    val amount = countdownText(BankBalance(entry.deltaUnits.absoluteValue).duration)
    return stringResource(if (entry.deltaUnits < 0) R.string.history_minus else R.string.history_plus, amount)
}

private fun LedgerType.labelRes() = when (this) {
    LedgerType.StartingBalance -> R.string.history_starting_balance
    LedgerType.Earning -> R.string.history_earning
    LedgerType.Session -> R.string.history_session
    LedgerType.Adjustment -> R.string.history_adjustment
    LedgerType.Bonus -> R.string.history_bonus
    LedgerType.Extension -> R.string.history_extension
    LedgerType.PauseEarning -> R.string.history_pause_earning
    LedgerType.ResumeEarning -> R.string.history_resume_earning
}

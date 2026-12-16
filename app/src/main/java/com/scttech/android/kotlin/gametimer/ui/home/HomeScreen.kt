package com.scttech.android.kotlin.gametimer.ui.home

import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExtendedFloatingActionButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.scttech.android.kotlin.gametimer.R
import com.scttech.android.kotlin.gametimer.domain.device.TvStatus
import com.scttech.android.kotlin.gametimer.domain.bank.BankPool
import com.scttech.android.kotlin.gametimer.domain.device.DeviceAction
import com.scttech.android.kotlin.gametimer.domain.device.DeviceIssue
import com.scttech.android.kotlin.gametimer.domain.device.HdmiInput
import com.scttech.android.kotlin.gametimer.domain.session.ChildSummary
import com.scttech.android.kotlin.gametimer.domain.session.SessionPhase
import com.scttech.android.kotlin.gametimer.ui.balanceText
import com.scttech.android.kotlin.gametimer.ui.countdownText
import com.scttech.android.kotlin.gametimer.ui.issueRes
import com.scttech.android.kotlin.gametimer.ui.messageRes
import com.scttech.android.kotlin.gametimer.ui.untilText

/** Everything the home screen can ask for. The defaults do nothing, which keeps previews and tests short. */
data class HomeActions(
    val onOpenSettings: () -> Unit = {},
    val onOpenHistory: (childId: Long) -> Unit = {},
    val onPauseEarning: (childId: Long, minutes: Int) -> Unit = { _, _ -> },
    val onResumeEarning: (childId: Long) -> Unit = {},
    val onAddChild: (name: String, startingMinutes: Int) -> Unit = { _, _ -> },
    val onRenameChild: (childId: Long, name: String) -> Unit = { _, _ -> },
    val onDeleteChild: (childId: Long) -> Unit = {},
    val onAdjust: (childId: Long, minutes: Int, pool: BankPool, note: String) -> Unit = { _, _, _, _ -> },
    val onStart: (childId: Long, minutes: Int?) -> Unit = { _, _ -> },
    val onStop: () -> Unit = {},
    val onExtend: (minutes: Int) -> Unit = {},
    val onReleaseLockout: () -> Unit = {},
    val onReapplyLockout: () -> Unit = {},
    val onDismissMessage: () -> Unit = {},
    val onDismissIssues: () -> Unit = {},
    val onCheckTv: () -> Unit = {},
    val onPairTv: () -> Unit = {},
)

@Composable
fun HomeRoute(
    onOpenSettings: () -> Unit,
    onOpenHistory: (childId: Long) -> Unit,
    viewModel: HomeViewModel = hiltViewModel(),
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    // A permission may have been changed in system settings while the app was in the background.
    LifecycleResumeEffect(viewModel) {
        viewModel.refreshReadiness()
        viewModel.checkTv()
        onPauseOrDispose { }
    }
    val actions = remember(viewModel, onOpenSettings, onOpenHistory) {
        HomeActions(
            onOpenSettings = onOpenSettings,
            onOpenHistory = onOpenHistory,
            onPauseEarning = viewModel::pauseEarning,
            onResumeEarning = viewModel::resumeEarning,
            onAddChild = viewModel::addChild,
            onRenameChild = viewModel::renameChild,
            onDeleteChild = viewModel::deleteChild,
            onAdjust = viewModel::adjust,
            onStart = viewModel::start,
            onStop = viewModel::stop,
            onExtend = viewModel::extend,
            onReleaseLockout = viewModel::releaseLockout,
            onReapplyLockout = viewModel::reapplyLockout,
            onDismissMessage = viewModel::dismissMessage,
            onDismissIssues = viewModel::dismissIssues,
            onCheckTv = viewModel::checkTv,
            onPairTv = viewModel::pairTv,
        )
    }
    HomeScreen(state, actions)
}

private sealed interface Dialog {
    data object AddChild : Dialog
    data class Start(val child: ChildSummary) : Dialog
    data class Adjust(val child: ChildSummary) : Dialog
    data class Pause(val child: ChildSummary) : Dialog
    data class Rename(val child: ChildSummary) : Dialog
    data class Delete(val child: ChildSummary) : Dialog
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun HomeScreen(state: HomeUiState, actions: HomeActions) {
    var dialog by remember { mutableStateOf<Dialog?>(null) }
    val liveSession = state.session?.phase?.isLive == true

    Scaffold(
        modifier = Modifier.fillMaxSize(),
        topBar = {
            TopAppBar(
                title = { Text(stringResource(R.string.home_title)) },
                actions = {
                    TextButton(onClick = actions.onOpenSettings, modifier = Modifier.testTag("open_settings")) {
                        Text(stringResource(R.string.settings_title))
                    }
                },
            )
        },
        floatingActionButton = {
            ExtendedFloatingActionButton(
                onClick = { dialog = Dialog.AddChild },
                modifier = Modifier.testTag("add_child"),
            ) { Text(stringResource(R.string.add_profile)) }
        },
    ) { padding ->
        Column(
            modifier = Modifier.fillMaxSize().padding(padding).padding(horizontal = 16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            // Pinned above the list: a panel inserted into a scrolled list would be pushed out of view.
            state.message?.let { message ->
                Banner(
                    text = stringResource(message.res),
                    actionLabel = stringResource(R.string.dismiss),
                    onAction = actions.onDismissMessage,
                    tag = "message",
                )
            }
            if (!state.readiness.ready) {
                Banner(
                    text = stringResource(
                        if (!state.readiness.notificationsAllowed) R.string.home_not_ready_notifications
                        else R.string.home_not_ready_battery,
                    ),
                    actionLabel = stringResource(R.string.fix),
                    onAction = actions.onOpenSettings,
                    tag = "not_ready",
                )
            }
            TvBanner(state.tv, actions.tvActions())
            if (state.issues.isNotEmpty()) {
                Column {
                    state.issues.forEach { IssueBanner(it) }
                    TextButton(onClick = actions.onDismissIssues, modifier = Modifier.testTag("dismiss_issues")) {
                        Text(stringResource(R.string.dismiss))
                    }
                }
            }
            state.session?.let { session -> SessionPanel(session, actions) }

            LazyColumn(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
            if (state.loaded && state.children.isEmpty()) {
                item(key = "empty") {
                    Column(
                        modifier = Modifier.fillMaxWidth().padding(vertical = 24.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(16.dp),
                    ) {
                        Image(
                            painter = painterResource(R.drawable.gametimer_logo),
                            contentDescription = stringResource(R.string.logo_description),
                            modifier = Modifier.size(220.dp).testTag("logo"),
                        )
                        Text(
                            stringResource(R.string.no_profiles),
                            modifier = Modifier.testTag("no_profiles"),
                            style = MaterialTheme.typography.bodyLarge,
                        )
                    }
                }
            }
            items(state.children, key = { it.child.id }) { summary ->
                ChildCard(
                    summary = summary,
                    canStart = !liveSession && !summary.balance.isEmpty,
                    onStart = {
                        actions.onCheckTv()
                        dialog = Dialog.Start(summary)
                    },
                    onAdjust = { dialog = Dialog.Adjust(summary) },
                    onHistory = { actions.onOpenHistory(summary.child.id) },
                    onPause = { dialog = Dialog.Pause(summary) },
                    onRename = { dialog = Dialog.Rename(summary) },
                    onDelete = { dialog = Dialog.Delete(summary) },
                )
            }
            }
        }
    }

    when (val current = dialog) {
        null -> Unit
        Dialog.AddChild -> ProfileDialog(
            title = stringResource(R.string.add_profile),
            initialName = "",
            showStartingBalance = true,
            onConfirm = { name, minutes ->
                actions.onAddChild(name, minutes)
                dialog = null
            },
            onDismiss = { dialog = null },
        )
        is Dialog.Rename -> ProfileDialog(
            title = stringResource(R.string.rename_profile),
            initialName = current.child.child.name,
            showStartingBalance = false,
            onConfirm = { name, _ ->
                actions.onRenameChild(current.child.child.id, name)
                dialog = null
            },
            onDismiss = { dialog = null },
        )
        is Dialog.Delete -> ConfirmDeleteDialog(
            name = current.child.child.name,
            onConfirm = {
                actions.onDeleteChild(current.child.child.id)
                dialog = null
            },
            onDismiss = { dialog = null },
        )
        is Dialog.Start -> StartDialog(
            name = current.child.child.name,
            availableMinutes = current.child.balance.total.duration.inWholeMinutes.toInt(),
            onStart = { minutes ->
                actions.onStart(current.child.child.id, minutes)
                dialog = null
            },
            onDismiss = { dialog = null },
            tv = state.tv,
            tvActions = actions.tvActions(),
        )
        is Dialog.Pause -> PauseDialog(
            name = current.child.child.name,
            pausedUntil = current.child.earningPausedUntil,
            onPause = { minutes ->
                actions.onPauseEarning(current.child.child.id, minutes)
                dialog = null
            },
            onResume = {
                actions.onResumeEarning(current.child.child.id)
                dialog = null
            },
            onDismiss = { dialog = null },
        )
        is Dialog.Adjust -> AdjustDialog(
            name = current.child.child.name,
            onApply = { minutes, pool, note ->
                actions.onAdjust(current.child.child.id, minutes, pool, note)
                dialog = null
            },
            onDismiss = { dialog = null },
        )
    }
}

private fun HomeActions.tvActions() = TvActions(onCheck = onCheckTv, onPair = onPairTv, onOpenSettings = onOpenSettings)

@Composable
private fun Banner(text: String, actionLabel: String, onAction: () -> Unit, tag: String) {
    Card(
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.errorContainer),
        modifier = Modifier.fillMaxWidth().testTag(tag),
    ) {
        Row(
            modifier = Modifier.padding(12.dp).fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Text(text, modifier = Modifier.weight(1f), color = MaterialTheme.colorScheme.onErrorContainer)
            TextButton(onClick = onAction) { Text(actionLabel) }
        }
    }
}

@Composable
private fun IssueBanner(issue: DeviceIssue) {
    val text = stringResource(issue.action.issueRes())
    Card(
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.errorContainer),
        modifier = Modifier.fillMaxWidth().padding(bottom = 8.dp).testTag("issue_${issue.action.name}"),
    ) {
        Column(modifier = Modifier.padding(12.dp)) {
            Text(text, color = MaterialTheme.colorScheme.onErrorContainer)
            Text(
                stringResource(issue.reason.messageRes()),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onErrorContainer,
                modifier = Modifier.testTag("issue_reason_${issue.action.name}"),
            )
        }
    }
}

@Composable
private fun SessionPanel(session: SessionUi, actions: HomeActions) {
    Card(
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.primaryContainer),
        modifier = Modifier.fillMaxWidth().testTag("session_panel"),
    ) {
        Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(
                stringResource(
                    if (session.isFreePlay) R.string.session_free_play else R.string.session_timed,
                    session.childName,
                ),
                style = MaterialTheme.typography.titleMedium,
            )
            Text(
                if (session.phase.isLocked) stringResource(R.string.time_is_up) else countdownText(session.remaining),
                style = MaterialTheme.typography.displayMedium,
                modifier = Modifier.testTag("countdown"),
            )
            Text(
                stringResource(
                    when (session.phase) {
                        SessionPhase.Running -> R.string.phase_running
                        SessionPhase.FirstWarning -> R.string.phase_first_warning
                        SessionPhase.FinalWarning -> R.string.phase_final_warning
                        SessionPhase.Expired -> R.string.phase_locked
                        SessionPhase.PowerCut -> R.string.phase_power_cut
                        SessionPhase.Ended -> R.string.phase_running
                    },
                ),
                modifier = Modifier.testTag("phase"),
            )
            session.powerCutIn?.let { cutIn ->
                Text(
                    stringResource(R.string.power_cut_in, countdownText(cutIn)),
                    modifier = Modifier.testTag("power_cut_in"),
                )
            }
            if (session.phase.isLive) {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(onClick = actions.onStop, modifier = Modifier.testTag("stop")) {
                        Text(stringResource(R.string.stop))
                    }
                    OutlinedButton(onClick = { actions.onExtend(EXTEND_MINUTES) }, modifier = Modifier.testTag("extend")) {
                        Text(stringResource(R.string.extend_minutes, EXTEND_MINUTES))
                    }
                }
            } else {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(onClick = actions.onReleaseLockout, modifier = Modifier.testTag("release")) {
                        Text(stringResource(R.string.release_lockout))
                    }
                    OutlinedButton(onClick = actions.onReapplyLockout, modifier = Modifier.testTag("reapply")) {
                        Text(stringResource(R.string.reapply_lockout))
                    }
                }
            }
        }
    }
}

@Composable
private fun ChildCard(
    summary: ChildSummary,
    canStart: Boolean,
    onStart: () -> Unit,
    onAdjust: () -> Unit,
    onHistory: () -> Unit,
    onPause: () -> Unit,
    onRename: () -> Unit,
    onDelete: () -> Unit,
) {
    val id = summary.child.id
    Card(modifier = Modifier.fillMaxWidth().testTag("child_$id")) {
        Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(summary.child.name, style = MaterialTheme.typography.titleLarge)
            Text(balanceText(summary.balance), modifier = Modifier.testTag("balance_$id"))
            summary.earningPausedUntil?.let { until ->
                Text(
                    stringResource(R.string.earning_paused_until, untilText(until)),
                    color = MaterialTheme.colorScheme.error,
                    modifier = Modifier.testTag("paused_$id"),
                )
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(onClick = onStart, enabled = canStart, modifier = Modifier.testTag("start_$id")) {
                    Text(stringResource(R.string.start))
                }
                OutlinedButton(onClick = onAdjust, modifier = Modifier.testTag("adjust_$id")) {
                    Text(stringResource(R.string.adjust))
                }
                OutlinedButton(onClick = onHistory, modifier = Modifier.testTag("history_$id")) {
                    Text(stringResource(R.string.history))
                }
            }
            Row {
                TextButton(onClick = onPause, modifier = Modifier.testTag("pause_$id")) {
                    Text(stringResource(if (summary.earningPausedUntil != null) R.string.paused else R.string.pause_earning))
                }
                TextButton(onClick = onRename, modifier = Modifier.testTag("rename_$id")) {
                    Text(stringResource(R.string.rename))
                }
                TextButton(onClick = onDelete, modifier = Modifier.testTag("delete_$id")) {
                    Text(stringResource(R.string.delete))
                }
            }
        }
    }
}

private const val EXTEND_MINUTES = 5

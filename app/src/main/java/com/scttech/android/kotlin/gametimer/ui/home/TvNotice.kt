package com.scttech.android.kotlin.gametimer.ui.home

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.scttech.android.kotlin.gametimer.R
import com.scttech.android.kotlin.gametimer.domain.device.DeviceFailure
import com.scttech.android.kotlin.gametimer.domain.device.TvStatus
import com.scttech.android.kotlin.gametimer.ui.messageRes

/** What the parent can do about a TV that is not ready. */
data class TvActions(
    val onCheck: () -> Unit = {},
    val onPair: () -> Unit = {},
    val onOpenSettings: () -> Unit = {},
)

/**
 * The home screen warning. It stays quiet about a TV that does not answer, which is normal while the TV is off;
 * the start dialog reports that.
 */
@Composable
fun TvBanner(status: TvStatus, actions: TvActions) {
    val worthShowing = when (status) {
        TvStatus.Pairing, TvStatus.AwaitingApproval -> true
        is TvStatus.Problem -> status.afterPairing || status.reason != DeviceFailure.Unreachable
        TvStatus.Unchecked, TvStatus.Checking, TvStatus.Ready -> false
    }
    if (!worthShowing) return
    Card(
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.errorContainer),
        modifier = Modifier.fillMaxWidth().testTag("tv_banner"),
    ) {
        Column(modifier = Modifier.padding(12.dp)) { TvNotice(status, actions) }
    }
}

/** Says what is happening with the TV, with buttons to fix it. Shows nothing when all is well. */
@Composable
fun TvNotice(status: TvStatus, actions: TvActions) {
    when (status) {
        TvStatus.Unchecked, TvStatus.Ready -> Unit
        TvStatus.Checking -> TvText(stringResource(R.string.tv_checking))
        TvStatus.Pairing -> TvText(stringResource(R.string.tv_pair_connecting))
        TvStatus.AwaitingApproval -> TvText(stringResource(R.string.tv_pair_waiting))
        is TvStatus.Problem -> TvProblem(status, actions)
    }
}

@Composable
private fun TvText(text: String) {
    Text(text, modifier = Modifier.testTag("tv_status"))
}

@Composable
private fun TvProblem(problem: TvStatus.Problem, actions: TvActions) {
    Column {
        TvText(stringResource(R.string.tv_not_ready, stringResource(problem.reason.messageRes())))
        Row {
            if (problem.canPair) {
                TextButton(onClick = actions.onPair, modifier = Modifier.testTag("tv_pair_now")) {
                    Text(stringResource(R.string.tv_pair))
                }
            } else {
                TextButton(onClick = actions.onOpenSettings, modifier = Modifier.testTag("tv_settings")) {
                    Text(stringResource(R.string.settings_title))
                }
            }
            TextButton(onClick = actions.onCheck, modifier = Modifier.testTag("tv_check")) {
                Text(stringResource(R.string.tv_check_again))
            }
        }
    }
}

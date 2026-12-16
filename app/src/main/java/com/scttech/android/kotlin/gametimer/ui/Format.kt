package com.scttech.android.kotlin.gametimer.ui

import androidx.compose.runtime.Composable
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import com.scttech.android.kotlin.gametimer.R
import androidx.annotation.StringRes
import com.scttech.android.kotlin.gametimer.domain.bank.Balance
import com.scttech.android.kotlin.gametimer.domain.device.DeviceAction
import com.scttech.android.kotlin.gametimer.domain.device.DeviceFailure
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle
import kotlin.time.Duration

@Composable
fun minutesText(minutes: Long): String =
    pluralStringResource(R.plurals.minutes, minutes.toInt(), minutes.toInt())

/** "1 hour", "30 minutes", "1 hour 30 minutes": a length of time the parent picked. */
@Composable
fun durationText(totalMinutes: Int): String {
    val hours = totalMinutes / 60
    val minutes = totalMinutes % 60
    val hoursText = pluralStringResource(R.plurals.hours, hours, hours)
    return when {
        hours == 0 -> minutesText(minutes.toLong())
        minutes == 0 -> hoursText
        else -> stringResource(R.string.hours_and_minutes, hoursText, minutesText(minutes.toLong()))
    }
}

/** When a pause ends: the time alone if that is today, otherwise with the date. */
fun untilText(until: Instant, zone: ZoneId = ZoneId.systemDefault(), today: LocalDate = LocalDate.now(zone)): String {
    val local = until.atZone(zone)
    val formatter = if (local.toLocalDate() == today) {
        DateTimeFormatter.ofLocalizedTime(FormatStyle.SHORT)
    } else {
        DateTimeFormatter.ofLocalizedDateTime(FormatStyle.MEDIUM, FormatStyle.SHORT)
    }
    return formatter.format(local)
}

@Composable
fun countdownText(duration: Duration): String {
    val seconds = duration.inWholeSeconds.coerceAtLeast(0)
    return stringResource(R.string.countdown, seconds / 60, seconds % 60)
}

@Composable
fun balanceText(balance: Balance): String {
    val earned = minutesText(balance.earned.duration.inWholeMinutes)
    return if (balance.bonus.isEmpty) {
        stringResource(R.string.balance_earned, earned)
    } else {
        stringResource(R.string.balance_earned_bonus, earned, minutesText(balance.bonus.duration.inWholeMinutes))
    }
}

/** What the parent should do about a failed device call. */
@StringRes
fun DeviceFailure.messageRes(): Int = when (this) {
    DeviceFailure.Unreachable -> R.string.failure_unreachable
    DeviceFailure.NotConfigured -> R.string.failure_not_configured
    DeviceFailure.AuthFailed -> R.string.failure_auth
    DeviceFailure.Rejected -> R.string.failure_rejected
    DeviceFailure.BadResponse -> R.string.failure_bad_response
    DeviceFailure.NotPaired -> R.string.failure_not_paired
    DeviceFailure.CertificateChanged -> R.string.failure_certificate_changed
}

/** What could not be done, in words the parent understands. */
@StringRes
fun DeviceAction.issueRes(): Int = when (this) {
    DeviceAction.ShowStart -> R.string.issue_show_start
    DeviceAction.ShowWarning -> R.string.issue_show_warning
    DeviceAction.Lock -> R.string.issue_lock
    DeviceAction.Unlock -> R.string.issue_unlock
    DeviceAction.PlugOn -> R.string.issue_plug_on
    DeviceAction.PlugOff -> R.string.issue_plug_off
}

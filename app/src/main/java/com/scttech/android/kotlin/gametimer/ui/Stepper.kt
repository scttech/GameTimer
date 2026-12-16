package com.scttech.android.kotlin.gametimer.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.platform.testTag
import com.scttech.android.kotlin.gametimer.R

/** A label with a value and minus/plus buttons. */
@Composable
fun Stepper(
    label: String,
    valueText: String,
    onDecrease: () -> Unit,
    onIncrease: () -> Unit,
    tag: String,
    modifier: Modifier = Modifier,
    decreaseEnabled: Boolean = true,
    increaseEnabled: Boolean = true,
) {
    Row(
        modifier = modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(label, style = MaterialTheme.typography.bodyLarge)
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            val decrease = stringResource(R.string.decrease_value, label)
            FilledTonalIconButton(
                onClick = onDecrease,
                enabled = decreaseEnabled,
                modifier = Modifier.testTag("${tag}_minus").semantics { contentDescription = decrease },
            ) { Text(stringResource(R.string.minus_symbol)) }
            Text(valueText, modifier = Modifier.testTag("${tag}_value"), style = MaterialTheme.typography.titleMedium)
            val increase = stringResource(R.string.increase_value, label)
            FilledTonalIconButton(
                onClick = onIncrease,
                enabled = increaseEnabled,
                modifier = Modifier.testTag("${tag}_plus").semantics { contentDescription = increase },
            ) { Text(stringResource(R.string.plus_symbol)) }
        }
    }
}

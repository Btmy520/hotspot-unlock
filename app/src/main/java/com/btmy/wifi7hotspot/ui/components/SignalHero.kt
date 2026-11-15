package com.btmy.wifi7hotspot.ui.components

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.LoadingIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import com.btmy.wifi7hotspot.R
import com.btmy.wifi7hotspot.ui.screens.home.HomeSample
import com.btmy.wifi7hotspot.ui.screens.home.SignalState
import com.btmy.wifi7hotspot.ui.theme.AppSpacing
import com.btmy.wifi7hotspot.ui.theme.AppTheme
import com.btmy.wifi7hotspot.ui.theme.tabularNumbers

/** Static UI contract: sample values never claim to be device observations. */
@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
fun SignalHero(sample: HomeSample, modifier: Modifier = Modifier) {
    val state = sample.state
    val stateLabel = stringResource(state.label)
    Card(
        modifier.fillMaxWidth().semantics { stateDescription = stateLabel },
        shape = MaterialTheme.shapes.extraLarge,
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.primaryContainer,
            contentColor = MaterialTheme.colorScheme.onPrimaryContainer,
        ),
    ) {
        Column(
            Modifier.padding(AppSpacing.card),
            verticalArrangement = Arrangement.spacedBy(AppSpacing.titleGap),
        ) {
            Text(stringResource(R.string.ui_home_sample), style = MaterialTheme.typography.labelLarge)
            Text(stateLabel, style = MaterialTheme.typography.headlineSmall)
            Text(stringResource(state.detail), style = MaterialTheme.typography.bodyLarge)
            if ((state == SignalState.Starting || state == SignalState.Stopping) && !AppTheme.reducedMotion) {
                LoadingIndicator()
            }
            Text(sample.channel?.let { stringResource(R.string.ui_home_channel_value, it) } ?: "--",
                style = MaterialTheme.typography.displaySmall.tabularNumbers())
            Text(sample.widthMhz?.let { stringResource(R.string.ui_home_radio_value, it) }
                ?: stringResource(R.string.ui_home_no_radio), style = MaterialTheme.typography.bodyLarge)
            Text(stringResource(R.string.ui_home_client_phy), style = MaterialTheme.typography.titleMedium)
            Text(sample.clientRateMbps?.let { stringResource(R.string.ui_home_rate_value, it) } ?: "--",
                style = MaterialTheme.typography.headlineSmall.tabularNumbers())
            Text(stringResource(R.string.ui_home_phy_evidence), style = MaterialTheme.typography.bodyMedium)
            // UI-03 does not wire a real action. No clickable control may fabricate success.
            Button(onClick = {}, enabled = false, modifier = Modifier.fillMaxWidth()) {
                Text(stringResource(state.action))
            }
            Text(stringResource(R.string.ui_home_action_unavailable), style = MaterialTheme.typography.bodyMedium)
        }
    }
}

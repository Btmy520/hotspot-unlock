package com.btmy.wifi7hotspot.ui.components

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.TextButton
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
            Row(horizontalArrangement = Arrangement.spacedBy(AppSpacing.titleGap)) {
                Text(stateLabel, Modifier.weight(1f), style = MaterialTheme.typography.headlineSmall)
                TextButton(onClick = {}, enabled = false) { Text(stringResource(R.string.btn_refresh)) }
            }
            Text(stringResource(state.detail), style = MaterialTheme.typography.bodyLarge)
            if ((state == SignalState.Starting || state == SignalState.Stopping) && !AppTheme.reducedMotion) {
                LoadingIndicator()
            }
            Text(stringResource(R.string.label_ssid) +
                if (state == SignalState.Running) stringResource(R.string.ui_layout_sample_ssid) else "--",
                style = MaterialTheme.typography.titleMedium)
            val tiles: List<@Composable (Modifier) -> Unit> = listOf(
                { tile -> MetricTile(stringResource(R.string.metric_rate_label),
                    sample.clientRateMbps?.toString(), "Mbps",
                    sample.widthMhz?.let { stringResource(R.string.ui_layout_width_value, it) }
                        ?: stringResource(R.string.ui_home_no_data), tile) },
                { tile -> MetricTile(stringResource(R.string.metric_channel_label),
                    sample.channel?.toString(), null,
                    if (sample.channel != null) "5 GHz" else stringResource(R.string.ui_home_no_data), tile) },
                { tile -> MetricTile(stringResource(R.string.metric_proto_label),
                    if (state == SignalState.Running) "802.11ax" else null, null,
                    stringResource(R.string.ui_home_protocol_evidence), tile) },
                { tile -> MetricTile(stringResource(R.string.metric_sec_label),
                    if (state == SignalState.Running) "WPA3-SAE" else null, null,
                    stringResource(R.string.ui_home_sample_evidence), tile) },
            )
            // Keep the legacy 2×2 order. Large accessibility fonts get a readable single column.
            if (LocalDensity.current.fontScale >= LargeFontThreshold) {
                tiles.forEach { it(Modifier.fillMaxWidth()) }
            } else {
                tiles.chunked(2).forEach { row ->
                    Row(horizontalArrangement = Arrangement.spacedBy(AppSpacing.cardGap)) {
                        row.forEach { it(Modifier.weight(1f)) }
                    }
                }
            }
            Text(stringResource(R.string.ui_home_phy_evidence), style = MaterialTheme.typography.bodyMedium)
        }
    }
}

private const val LargeFontThreshold = 1.5f

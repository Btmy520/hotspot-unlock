package com.btmy.wifi7hotspot.ui.screens.home

import android.content.res.Configuration
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Button
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.TextButton
import androidx.compose.material3.Card
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.tooling.preview.PreviewParameter
import androidx.compose.ui.tooling.preview.PreviewParameterProvider
import com.btmy.wifi7hotspot.R
import com.btmy.wifi7hotspot.ui.components.MetricTile
import com.btmy.wifi7hotspot.ui.components.SignalHero
import com.btmy.wifi7hotspot.ui.theme.AppSpacing
import com.btmy.wifi7hotspot.ui.theme.AppTheme

// These states describe presentation samples, never CLI responses or inferred radio capabilities.
enum class SignalState(val label: Int, val detail: Int, val action: Int) {
    Idle(R.string.ui_home_idle, R.string.ui_home_idle_detail, R.string.ui_home_start),
    Starting(R.string.ui_home_starting, R.string.ui_home_starting_detail, R.string.ui_home_starting),
    Running(R.string.ui_home_running, R.string.ui_home_running_detail, R.string.ui_home_stop),
    Stopping(R.string.ui_home_stopping, R.string.ui_home_stopping_detail, R.string.ui_home_stopping),
    Error(R.string.ui_home_error, R.string.ui_home_error_detail, R.string.ui_home_retry),
    Unknown(R.string.ui_home_unknown, R.string.ui_home_unknown_detail, R.string.ui_home_refresh),
}

data class HomeSample(
    val state: SignalState,
    val channel: Int? = null,
    val widthMhz: Int? = null,
    val clientRateMbps: Int? = null,
) {
    companion object {
        fun forState(state: SignalState) = if (state == SignalState.Running) {
            HomeSample(state, channel = 36, widthMhz = 80, clientRateMbps = 1201)
        } else HomeSample(state)
    }
}

/** Preserve the legacy single-page information order while business sections are migrated. */
@Composable
fun HomeScreen(sample: HomeSample, modifier: Modifier = Modifier) {
    Column(modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(AppSpacing.cardGap)) {
        Text(stringResource(R.string.app_name), style = MaterialTheme.typography.headlineSmall)
        OutlinedButton(onClick = {}, enabled = false) { Text(stringResource(R.string.language_title)) }
        Text(stringResource(R.string.ui_layout_permission_hint), style = MaterialTheme.typography.bodyMedium)
        Row(horizontalArrangement = Arrangement.spacedBy(AppSpacing.titleGap)) {
            Text(stringResource(R.string.privilege_unchecked), Modifier.weight(1f),
                style = MaterialTheme.typography.bodyLarge)
            Button(onClick = {}, enabled = false) { Text(stringResource(R.string.btn_privilege)) }
        }
        SignalHero(sample)
        Card {
            Column(Modifier.padding(AppSpacing.card), verticalArrangement = Arrangement.spacedBy(AppSpacing.titleGap)) {
                Text(stringResource(R.string.ui_layout_radio), style = MaterialTheme.typography.titleLarge)
                Text(stringResource(R.string.ui_layout_form_hint), style = MaterialTheme.typography.bodyMedium)
                DraftChoices(stringResource(R.string.ui_layout_band), listOf("2.4 GHz", "5 GHz", "6 GHz"))
                DraftChoices(stringResource(R.string.ui_home_width), listOf("20", "40", "80", "160", "320 MHz"))
                Text(stringResource(R.string.ui_layout_channel), style = MaterialTheme.typography.titleMedium)
                OutlinedButton(onClick = {}, enabled = false) { Text("--") }
                DraftChoices(stringResource(R.string.ui_home_security), listOf("WPA2", "WPA2/WPA3", "WPA3"))
                StaticToggle("Wi-Fi 7 (802.11be)")
                StaticToggle(stringResource(R.string.ui_layout_broadcast))
                Button(onClick = {}, enabled = false, modifier = Modifier.fillMaxWidth()) {
                    Text(stringResource(R.string.btn_apply_start))
                }
                OutlinedButton(onClick = {}, enabled = false, modifier = Modifier.fillMaxWidth()) {
                    Text(stringResource(R.string.btn_stop))
                }
                Text(stringResource(R.string.ui_home_action_unavailable), style = MaterialTheme.typography.bodyMedium)
            }
        }
        PendingSection(stringResource(R.string.control_title), stringResource(R.string.ui_layout_control_hint))
        PendingSection(stringResource(R.string.idle_title), stringResource(R.string.ui_layout_idle_hint))
        var expanded by rememberSaveable { mutableStateOf(false) }
        Card {
            Column(Modifier.padding(AppSpacing.card), verticalArrangement = Arrangement.spacedBy(AppSpacing.titleGap)) {
                Text(stringResource(R.string.diagnostics_title), style = MaterialTheme.typography.titleLarge)
                Text(stringResource(R.string.diagnostics_description), style = MaterialTheme.typography.bodyMedium)
                TextButton(onClick = { expanded = !expanded }) {
                    Text(stringResource(if (expanded) R.string.diagnostics_collapse else R.string.diagnostics_expand))
                }
                if (expanded) {
                    Text(stringResource(R.string.ui_layout_diagnostics_groups), style = MaterialTheme.typography.bodyLarge)
                    Text(stringResource(R.string.ui_layout_pending), style = MaterialTheme.typography.bodyMedium)
                }
            }
        }
    }
}

@Composable
private fun DraftChoices(label: String, choices: List<String>) {
    Text(label, style = MaterialTheme.typography.titleMedium)
    FlowRow(horizontalArrangement = Arrangement.spacedBy(AppSpacing.titleGap)) {
        choices.forEach { choice ->
            FilterChip(selected = false, onClick = {}, enabled = false, label = { Text(choice) })
        }
    }
}

@Composable
private fun StaticToggle(label: String) {
    Row(horizontalArrangement = Arrangement.spacedBy(AppSpacing.titleGap)) {
        Text(label, Modifier.weight(1f), style = MaterialTheme.typography.bodyLarge)
        Text(stringResource(R.string.ui_layout_pending), style = MaterialTheme.typography.bodyMedium)
    }
}

@Composable
private fun PendingSection(title: String, explanation: String) {
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(AppSpacing.card), verticalArrangement = Arrangement.spacedBy(AppSpacing.titleGap)) {
            Text(title, style = MaterialTheme.typography.titleLarge)
            Text(explanation, style = MaterialTheme.typography.bodyMedium)
            Text(stringResource(R.string.ui_layout_pending), style = MaterialTheme.typography.labelLarge)
        }
    }
}

/** Preview-only selector kept separate from the reusable HomeScreen. */
@Composable
fun HomeSampleGallery(modifier: Modifier = Modifier) {
    var route by rememberSaveable { mutableStateOf(SignalState.Unknown.name) }
    val state = SignalState.entries.firstOrNull { it.name == route } ?: SignalState.Unknown
    Column(modifier, verticalArrangement = Arrangement.spacedBy(AppSpacing.cardGap)) {
        Text(stringResource(R.string.ui_home_sample_selector), style = MaterialTheme.typography.titleMedium)
        FlowRow(horizontalArrangement = Arrangement.spacedBy(AppSpacing.titleGap)) {
            SignalState.entries.forEach { item ->
                FilterChip(selected = state == item, onClick = { route = item.name },
                    label = { Text(stringResource(item.label)) })
            }
        }
        HomeScreen(HomeSample.forState(state))
    }
}

class HomePreviewSamples : PreviewParameterProvider<HomeSample> {
    override val values = SignalState.entries.asSequence().map(HomeSample::forState)
}

@Preview(name = "Home / light", widthDp = 360, heightDp = 900)
@Preview(name = "Home / dark", widthDp = 360, heightDp = 900,
    uiMode = Configuration.UI_MODE_NIGHT_YES)
@Preview(name = "Home / 200%", widthDp = 360, heightDp = 900, fontScale = 2f)
@Preview(name = "Home / wide", widthDp = 840, heightDp = 900)
@Composable
private fun HomePreview(@PreviewParameter(HomePreviewSamples::class) sample: HomeSample) {
    AppTheme(dynamicColor = false) {
        HomeScreen(sample, Modifier.verticalScroll(rememberScrollState()).padding(AppSpacing.page))
    }
}

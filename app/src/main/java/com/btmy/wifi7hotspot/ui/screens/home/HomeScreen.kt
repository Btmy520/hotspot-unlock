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

/** Caller owns scrolling and insets. Content reflows into two columns with enough usable width. */
@Composable
fun HomeScreen(sample: HomeSample, modifier: Modifier = Modifier) {
    BoxWithConstraints(modifier.fillMaxWidth()) {
        if (maxWidth >= AppSpacing.railBreakpoint) {
            Row(horizontalArrangement = Arrangement.spacedBy(AppSpacing.cardGap)) {
                SignalHero(sample, Modifier.weight(1f))
                HomeMetrics(sample, Modifier.weight(1f))
            }
        } else {
            Column(verticalArrangement = Arrangement.spacedBy(AppSpacing.cardGap)) {
                SignalHero(sample)
                HomeMetrics(sample)
            }
        }
    }
}

@Composable
private fun HomeMetrics(sample: HomeSample, modifier: Modifier = Modifier) {
    Column(modifier, verticalArrangement = Arrangement.spacedBy(AppSpacing.cardGap)) {
        MetricTile(stringResource(R.string.ui_home_width), sample.widthMhz?.toString(), "MHz",
            stringResource(R.string.ui_home_sample_evidence), Modifier.fillMaxWidth())
        MetricTile(stringResource(R.string.ui_home_protocol),
            if (sample.state == SignalState.Running) "802.11ax" else null, null,
            stringResource(R.string.ui_home_protocol_evidence), Modifier.fillMaxWidth())
        MetricTile(stringResource(R.string.ui_home_security),
            if (sample.state == SignalState.Running) "WPA3-SAE" else null, null,
            stringResource(R.string.ui_home_sample_evidence), Modifier.fillMaxWidth())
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

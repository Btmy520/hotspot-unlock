package com.btmy.wifi7hotspot.ui.components

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Card
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import com.btmy.wifi7hotspot.R
import com.btmy.wifi7hotspot.ui.theme.AppSpacing
import com.btmy.wifi7hotspot.ui.theme.tabularNumbers

/** Missing data is explicit. The label, value, unit and evidence remain readable at large fonts. */
@Composable
fun MetricTile(label: String, value: String?, unit: String?, evidence: String, modifier: Modifier = Modifier) {
    Card(modifier, shape = MaterialTheme.shapes.medium) {
        Column(
            Modifier.fillMaxWidth().padding(AppSpacing.card),
            verticalArrangement = Arrangement.spacedBy(AppSpacing.titleGap),
        ) {
            Text(label, style = MaterialTheme.typography.titleMedium)
            Text(value ?: "--", style = MaterialTheme.typography.headlineSmall.tabularNumbers())
            if (value != null && unit != null) {
                Text(unit, style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            Text(if (value == null) stringResource(R.string.ui_home_no_data) else evidence,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

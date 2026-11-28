package com.btmy.wifi7hotspot.ui.components

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.btmy.wifi7hotspot.R
import com.btmy.wifi7hotspot.ui.theme.AppSpacing
import com.btmy.wifi7hotspot.ui.theme.tabularNumbers

/**
 * Compact RF telemetry metric tile displaying explicit missing-data placeholders (`--`) when [value] is null.
 * Keeps label, tabular value, unit, and evidence readable across standard and large accessibility fonts.
 * 中文：紧凑型射频遥测指标瓷砖，缺失观测值时显式展示 `--` 与无数据提示，并在大字号下保持完整可读。
 */
@Composable
fun MetricTile(
    label: String,
    value: String?,
    unit: String?,
    evidence: String,
    modifier: Modifier = Modifier,
    onClick: () -> Unit = {},
) {
    val largeFont = LocalDensity.current.fontScale >= TileLargeFontThreshold
    val tactile = rememberTactileCardState()
    Card(
        onClick = onClick,
        modifier = modifier.tactileCardMotion(tactile),
        shape = MaterialTheme.shapes.large,
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerHigh),
        elevation = flatCardElevation(),
        interactionSource = tactile.interactionSource,
    ) {
        Column(
            Modifier.fillMaxWidth().padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(AppSpacing.grid),
        ) {
            Text(
                label,
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = if (largeFont) Int.MAX_VALUE else 1,
                overflow = TextOverflow.Ellipsis,
            )
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(AppSpacing.grid),
                itemVerticalAlignment = Alignment.Bottom,
            ) {
                Text(
                    value ?: "--",
                    style = MaterialTheme.typography.titleLarge.tabularNumbers(),
                    fontWeight = FontWeight.SemiBold,
                    maxLines = if (largeFont) Int.MAX_VALUE else 1,
                    overflow = TextOverflow.Ellipsis,
                )
                if (value != null && unit != null) {
                    Text(
                        unit,
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(bottom = 3.dp),
                    )
                }
            }
            Text(
                if (value == null) stringResource(R.string.ui_home_no_data) else evidence,
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = if (largeFont) Int.MAX_VALUE else 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

private const val TileLargeFontThreshold = 1.5f

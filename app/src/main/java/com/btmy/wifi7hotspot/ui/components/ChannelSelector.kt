package com.btmy.wifi7hotspot.ui.components

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.DropdownMenuGroup
import androidx.compose.material3.DropdownMenuPopup
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.MenuDefaults
import androidx.compose.material3.SelectableDropdownMenuItem
import androidx.compose.material3.SplitButtonDefaults
import androidx.compose.material3.SplitButtonLayout
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.path
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.btmy.wifi7hotspot.R
import com.btmy.wifi7hotspot.RadioConfig
import com.btmy.wifi7hotspot.ui.screens.profiles.RadioDraftPolicy
import com.btmy.wifi7hotspot.ui.screens.profiles.WifiGeneration
import com.btmy.wifi7hotspot.ui.theme.AppSpacing
import com.btmy.wifi7hotspot.ui.theme.tabularNumbers

/**
 * Material 3 Expressive primary channel selector built on `SplitButtonLayout` + `DropdownMenuPopup` +
 * scrollable `DropdownMenuGroup` + `SelectableDropdownMenuItem`, showing each channel's bandwidth cap.
 * 中文：基于 Material 3 Expressive 拆分按钮与可滚动下拉菜单的主信道选择器，每项同时标注支持的频宽上限。
 */
@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
fun ChannelSelector(
    wifiGeneration: WifiGeneration,
    band: RadioConfig.Band,
    selectedChannel: Int,
    onSelectChannel: (Int) -> Unit,
    modifier: Modifier = Modifier,
    availableChannels: List<Int>? = null,
    enabled: Boolean = true,
) {
    val context = LocalContext.current
    var expanded by remember(band) { mutableStateOf(false) }
    val channelList = remember(band, availableChannels) {
        availableChannels ?: RadioConfig.getDefaultChannels(band, RadioDraftPolicy.MIN_BANDWIDTH_MHZ)
    }
    val options = remember(context, band, channelList) {
        RadioConfig.getChannelOptions(context, band, channelList)
    }
    val selectedOption = options.firstOrNull { it.channel == selectedChannel } ?: options.first()
    val chevronRotation by animateFloatAsState(
        targetValue = if (expanded) 180f else 0f,
        animationSpec = MaterialTheme.motionScheme.fastSpatialSpec(),
        label = "Channel split chevron",
    )

    Box(modifier.fillMaxWidth()) {
        SplitButtonLayout(
            modifier = Modifier.fillMaxWidth(),
            leadingButton = {
                SplitButtonDefaults.TonalLeadingButton(
                    onClick = { expanded = !expanded },
                    enabled = enabled,
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = AppSpacing.minimumTouchTarget),
                ) {
                    Icon(
                        imageVector = channelSignalIcon,
                        contentDescription = null,
                        modifier = Modifier.size(SplitButtonDefaults.LeadingIconSize),
                    )
                    Spacer(Modifier.size(ButtonDefaults.IconSpacing))
                    Text(
                        selectedOption.title,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        style = MaterialTheme.typography.labelLarge.tabularNumbers(),
                    )
                }
            },
            trailingButton = {
                SplitButtonDefaults.TonalTrailingButton(
                    checked = expanded,
                    onCheckedChange = { expanded = it },
                    enabled = enabled,
                    modifier = Modifier.heightIn(min = AppSpacing.minimumTouchTarget),
                ) {
                    Icon(
                        imageVector = channelChevronIcon,
                        contentDescription = stringResource(R.string.ui_channel_switch_desc),
                        modifier = Modifier
                            .size(SplitButtonDefaults.TrailingIconSize)
                            .graphicsLayer { rotationZ = chevronRotation },
                    )
                }
            },
        )
        DropdownMenuPopup(
            expanded = expanded,
            onDismissRequest = { expanded = false },
        ) {
            DropdownMenuGroup(
                shapes = MenuDefaults.groupShape(index = 0, count = 1),
                containerColor = MenuDefaults.groupStandardContainerColor,
            ) {
                // Constrain popup height and enable smooth scrolling for 5 GHz (26) & 6 GHz (61) channels.
                Column(
                    modifier = Modifier
                        .heightIn(max = ChannelMenuMaxHeight)
                        .verticalScroll(rememberScrollState()),
                ) {
                    options.forEachIndexed { index, option ->
                        val isSelected = option.channel == selectedOption.channel
                        val widths = RadioDraftPolicy.allowedBandwidths(wifiGeneration, band, option.channel)
                        val capLabel = if (widths.size == 1) {
                            stringResource(R.string.ui_profiles_width_value, widths.first())
                        } else {
                            stringResource(R.string.ui_profiles_width_range_short, widths.first(), widths.last())
                        }
                        SelectableDropdownMenuItem(
                            selected = isSelected,
                            onClick = {
                                onSelectChannel(option.channel)
                                expanded = false
                            },
                            text = {
                                Text(
                                    option.title,
                                    style = MaterialTheme.typography.bodyMedium.tabularNumbers(),
                                )
                            },
                            supportingText = {
                                Text(
                                    capLabel,
                                    style = MaterialTheme.typography.labelSmall.tabularNumbers(),
                                )
                            },
                            shapes = MenuDefaults.itemShape(index = index, count = options.size),
                            trailingContent = if (isSelected) {
                                {
                                    Icon(
                                        imageVector = channelCheckIcon,
                                        contentDescription = null,
                                        modifier = Modifier.size(MenuDefaults.TrailingIconSize),
                                    )
                                }
                            } else null,
                        )
                    }
                }
            }
        }
    }
}

private val ChannelMenuMaxHeight = 360.dp

// Rounded RF channel broadcast icon matching the app's Material Symbols stroke style.
private val channelSignalIcon = ImageVector.Builder(
    name = "ChannelSignal",
    defaultWidth = 20.dp,
    defaultHeight = 20.dp,
    viewportWidth = 24f,
    viewportHeight = 24f,
).apply {
    path(
        stroke = SolidColor(Color.Black),
        strokeLineWidth = 2f,
        strokeLineCap = StrokeCap.Round,
        strokeLineJoin = StrokeJoin.Round,
    ) {
        // Center RF node
        moveTo(12f, 10.5f)
        arcTo(1.5f, 1.5f, 0f, false, true, 12f, 13.5f)
        arcTo(1.5f, 1.5f, 0f, false, true, 12f, 10.5f)
        close()
        // Inner left & right signal arcs
        moveTo(8.8f, 8.8f)
        arcTo(4.5f, 4.5f, 0f, false, false, 8.8f, 15.2f)
        moveTo(15.2f, 8.8f)
        arcTo(4.5f, 4.5f, 0f, false, true, 15.2f, 15.2f)
        // Outer left & right signal arcs
        moveTo(5.6f, 5.6f)
        arcTo(9f, 9f, 0f, false, false, 5.6f, 18.4f)
        moveTo(18.4f, 5.6f)
        arcTo(9f, 9f, 0f, false, true, 18.4f, 18.4f)
    }
}.build()

private val channelChevronIcon = ImageVector.Builder(
    name = "ChannelChevron",
    defaultWidth = 20.dp,
    defaultHeight = 20.dp,
    viewportWidth = 24f,
    viewportHeight = 24f,
).apply {
    path(
        stroke = SolidColor(Color.Black),
        strokeLineWidth = 2.2f,
        strokeLineCap = StrokeCap.Round,
        strokeLineJoin = StrokeJoin.Round,
    ) {
        moveTo(6.5f, 9.5f); lineTo(12f, 15f); lineTo(17.5f, 9.5f)
    }
}.build()

private val channelCheckIcon = ImageVector.Builder(
    name = "ChannelCheck",
    defaultWidth = 20.dp,
    defaultHeight = 20.dp,
    viewportWidth = 24f,
    viewportHeight = 24f,
).apply {
    path(
        stroke = SolidColor(Color.Black),
        strokeLineWidth = 2.2f,
        strokeLineCap = StrokeCap.Round,
        strokeLineJoin = StrokeJoin.Round,
    ) {
        moveTo(5f, 12.5f); lineTo(10f, 17.5f); lineTo(19f, 7.5f)
    }
}.build()

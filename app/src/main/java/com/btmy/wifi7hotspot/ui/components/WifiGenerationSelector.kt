package com.btmy.wifi7hotspot.ui.components

import androidx.annotation.DrawableRes
import androidx.annotation.StringRes
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.size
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
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.btmy.wifi7hotspot.R
import com.btmy.wifi7hotspot.ui.screens.profiles.RadioDraftPolicy
import com.btmy.wifi7hotspot.ui.screens.profiles.WifiGeneration
import com.btmy.wifi7hotspot.ui.theme.AppSpacing

internal data class WifiGenerationUi(
    val generation: WifiGeneration,
    @param:StringRes val labelRes: Int,
    @param:StringRes val summaryRes: Int,
    @param:DrawableRes val iconRes: Int,
)

internal fun wifiGenerationUi(generation: WifiGeneration): WifiGenerationUi = when (generation) {
    WifiGeneration.WIFI_5 -> WifiGenerationUi(
        generation = WifiGeneration.WIFI_5,
        labelRes = R.string.ui_wifi_gen_5_label,
        summaryRes = R.string.ui_wifi_gen_5_summary,
        iconRes = R.drawable.ic_wifi_5,
    )
    WifiGeneration.WIFI_6 -> WifiGenerationUi(
        generation = WifiGeneration.WIFI_6,
        labelRes = R.string.ui_wifi_gen_6_label,
        summaryRes = R.string.ui_wifi_gen_6_summary,
        iconRes = R.drawable.ic_wifi_6,
    )
    WifiGeneration.WIFI_6E -> WifiGenerationUi(
        generation = WifiGeneration.WIFI_6E,
        labelRes = R.string.ui_wifi_gen_6e_label,
        summaryRes = R.string.ui_wifi_gen_6e_summary,
        iconRes = R.drawable.ic_wifi_6e,
    )
    WifiGeneration.WIFI_7 -> WifiGenerationUi(
        generation = WifiGeneration.WIFI_7,
        labelRes = R.string.ui_wifi_gen_7_label,
        summaryRes = R.string.ui_wifi_gen_7_summary,
        iconRes = R.drawable.ic_wifi_7,
    )
}

internal fun wifiGenerationSummaryRes(generation: WifiGeneration, canUse6Ghz: Boolean = true): Int =
    if (generation == WifiGeneration.WIFI_7 && !canUse6Ghz) {
        R.string.ui_wifi_gen_7_summary_no_root
    } else {
        wifiGenerationUi(generation).summaryRes
    }

/** Material 3 Expressive Wi-Fi generation selector (Wi-Fi 5 ~ Wi-Fi 7) built on SplitButtonLayout +
 * DropdownMenuPopup + DropdownMenuGroup + SelectableDropdownMenuItem.
 * Hides Root-only Wi-Fi 6E when [canUse6Ghz] is false.
 */
@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
fun WifiGenerationSelector(
    selected: WifiGeneration,
    onSelect: (WifiGeneration) -> Unit,
    modifier: Modifier = Modifier,
    canUse6Ghz: Boolean = true,
) {
    var expanded by remember { mutableStateOf(false) }
    val activeUi = wifiGenerationUi(selected)
    val items = remember(canUse6Ghz) {
        RadioDraftPolicy.allowedGenerations(canUse6Ghz).map(::wifiGenerationUi)
    }
    val chevronRotation by animateFloatAsState(
        targetValue = if (expanded) 180f else 0f,
        animationSpec = MaterialTheme.motionScheme.fastSpatialSpec(),
        label = "Wifi generation split chevron",
    )

    Box(modifier.fillMaxWidth()) {
        SplitButtonLayout(
            modifier = Modifier.fillMaxWidth(),
            leadingButton = {
                SplitButtonDefaults.TonalLeadingButton(
                    onClick = { expanded = !expanded },
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = AppSpacing.minimumTouchTarget),
                ) {
                    Icon(
                        painter = painterResource(activeUi.iconRes),
                        contentDescription = null,
                        modifier = Modifier.size(SplitButtonDefaults.LeadingIconSize),
                    )
                    Spacer(Modifier.size(ButtonDefaults.IconSpacing))
                    Text(
                        stringResource(activeUi.labelRes),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            },
            trailingButton = {
                SplitButtonDefaults.TonalTrailingButton(
                    checked = expanded,
                    onCheckedChange = { expanded = it },
                    modifier = Modifier.heightIn(min = AppSpacing.minimumTouchTarget),
                ) {
                    Icon(
                        imageVector = wifiGenChevronIcon,
                        contentDescription = stringResource(R.string.ui_wifi_gen_switch_desc),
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
                items.forEachIndexed { index, item ->
                    val isSelected = item.generation == selected
                    SelectableDropdownMenuItem(
                        selected = isSelected,
                        onClick = {
                            onSelect(item.generation)
                            expanded = false
                        },
                        text = { Text(stringResource(item.labelRes)) },
                        supportingText = {
                            Text(stringResource(wifiGenerationSummaryRes(item.generation, canUse6Ghz)))
                        },
                        shapes = MenuDefaults.itemShape(index = index, count = items.size),
                        leadingIcon = {
                            Icon(
                                painter = painterResource(item.iconRes),
                                contentDescription = null,
                                modifier = Modifier.size(MenuDefaults.LeadingIconSize),
                            )
                        },
                        trailingContent = if (isSelected) {
                            {
                                Icon(
                                    imageVector = wifiGenCheckIcon,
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

private val wifiGenChevronIcon = ImageVector.Builder(
    name = "WifiGenChevron",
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

private val wifiGenCheckIcon = ImageVector.Builder(
    name = "WifiGenCheck",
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

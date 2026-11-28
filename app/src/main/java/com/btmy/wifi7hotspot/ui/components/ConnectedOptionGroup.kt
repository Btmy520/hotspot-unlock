package com.btmy.wifi7hotspot.ui.components

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.material3.ButtonGroupDefaults
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.ToggleButton
import androidx.compose.material3.ToggleButtonDefaults
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.btmy.wifi7hotspot.ui.theme.AppSpacing

/**
 * Material 3 Expressive borderless connected pill button group (`ToggleButton` + `ButtonGroupDefaults`).
 * Isolates `@ExperimentalMaterial3ExpressiveApi` in one wrapper, uses tonal fills without hard outlines,
 * morphs the selected button into a full pill, and wraps cleanly via `FlowRow` at `>= 1.5x` font scale.
 * 中文：无描边 Material 3 Expressive 联结胶囊单选按钮组，将实验 API 收口在单一封装内，选中态平滑变形为
 * 完整胶囊，并在 `>= 1.5x` 大字号无障碍模式下自动折行。
 */
@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
fun ConnectedOptionGroup(
    choices: List<String>,
    selectedIndex: Int? = null,
    enabled: Boolean = false,
    isOptionEnabled: (Int) -> Boolean = { enabled },
    onSelect: (Int) -> Unit = {},
    modifier: Modifier = Modifier,
) {
    val colors = ToggleButtonDefaults.colors(
        containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
        contentColor = MaterialTheme.colorScheme.onSurfaceVariant,
        checkedContainerColor = MaterialTheme.colorScheme.primary,
        checkedContentColor = MaterialTheme.colorScheme.onPrimary,
    )
    if (LocalDensity.current.fontScale >= LargeFontThreshold) {
        FlowRow(
            modifier = modifier.fillMaxWidth().selectableGroup(),
            horizontalArrangement = Arrangement.spacedBy(AppSpacing.titleGap),
            verticalArrangement = Arrangement.spacedBy(AppSpacing.grid),
        ) {
            choices.forEachIndexed { index, choice ->
                ToggleButton(
                    checked = selectedIndex == index,
                    onCheckedChange = { onSelect(index) },
                    enabled = enabled && isOptionEnabled(index),
                    colors = colors,
                    contentPadding = PaddingValues(horizontal = 14.dp, vertical = 10.dp),
                    modifier = Modifier
                        .heightIn(min = AppSpacing.minimumTouchTarget)
                        .semantics { role = Role.RadioButton },
                ) {
                    Text(choice)
                }
            }
        }
    } else {
        Row(
            modifier = modifier.fillMaxWidth().selectableGroup(),
            horizontalArrangement = Arrangement.spacedBy(ButtonGroupDefaults.ConnectedSpaceBetween),
        ) {
            choices.forEachIndexed { index, choice ->
                val isSelected = selectedIndex == index
                val shapes = when {
                    choices.size <= 1 -> ToggleButtonDefaults.shapesFor(ToggleButtonDefaults.MinHeight)
                    index == 0 -> ButtonGroupDefaults.connectedLeadingButtonShapes()
                    index == choices.lastIndex -> ButtonGroupDefaults.connectedTrailingButtonShapes()
                    else -> ButtonGroupDefaults.connectedMiddleButtonShapes()
                }
                // Give wider labels (e.g. "WPA2/WPA3") proportionally more room so compact phones
                // never ellipsize while short band labels (2.4/5/6 GHz) stay evenly balanced.
                val itemWeight = if (choice.length > WideOptionCharThreshold) 1.35f else 1f
                ToggleButton(
                    checked = isSelected,
                    onCheckedChange = { onSelect(index) },
                    enabled = enabled && isOptionEnabled(index),
                    shapes = shapes,
                    colors = colors,
                    contentPadding = PaddingValues(horizontal = 6.dp, vertical = 10.dp),
                    modifier = Modifier
                        .weight(itemWeight)
                        .heightIn(min = AppSpacing.minimumTouchTarget)
                        .semantics { role = Role.RadioButton },
                ) {
                    Text(
                        choice,
                        style = MaterialTheme.typography.labelMedium,
                        fontWeight = if (isSelected) FontWeight.SemiBold else FontWeight.Medium,
                        maxLines = 1,
                        softWrap = false,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }
    }
}

private const val LargeFontThreshold = 1.5f
private const val WideOptionCharThreshold = 7

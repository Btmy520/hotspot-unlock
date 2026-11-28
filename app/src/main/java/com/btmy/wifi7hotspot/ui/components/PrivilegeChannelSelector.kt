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
import com.btmy.wifi7hotspot.PrivilegeState
import com.btmy.wifi7hotspot.R
import com.btmy.wifi7hotspot.ui.theme.AppSpacing

/**
 * Presentation metadata mapping a [PrivilegeState.Backend] to localized labels and icon resources.
 * 中文：将特权通道枚举 [PrivilegeState.Backend] 映射到展示文案与图标资源的视图元数据。
 */
internal data class PrivilegeBackendUi(
    val backend: PrivilegeState.Backend,
    @param:StringRes val labelRes: Int,
    @param:StringRes val summaryRes: Int,
    @param:DrawableRes val iconRes: Int,
)

/**
 * Resolves UI metadata (label, summary, icon) for the given [PrivilegeState.Backend].
 * 中文：返回指定特权通道 [PrivilegeState.Backend] 对应的展示名称、说明与图标资源。
 */
internal fun privilegeBackendUi(backend: PrivilegeState.Backend): PrivilegeBackendUi = when (backend) {
    PrivilegeState.Backend.ROOT -> PrivilegeBackendUi(
        backend = PrivilegeState.Backend.ROOT,
        labelRes = R.string.ui_privilege_root_label,
        summaryRes = R.string.ui_privilege_root_summary,
        iconRes = R.drawable.ic_root,
    )
    PrivilegeState.Backend.SHIZUKU -> PrivilegeBackendUi(
        backend = PrivilegeState.Backend.SHIZUKU,
        labelRes = R.string.ui_privilege_adb_label,
        summaryRes = R.string.ui_privilege_adb_summary,
        iconRes = R.drawable.ic_adb,
    )
}

/**
 * Material 3 Expressive privilege channel switcher built on `SplitButtonLayout` + `DropdownMenuPopup` +
 * `DropdownMenuGroup` + `SelectableDropdownMenuItem`, isolating experimental APIs in one wrapper.
 * 中文：基于 Material 3 Expressive 拆分按钮的特权通道切换器（Root / Shizuku），统一隔离实验性组件注解。
 */
@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
fun PrivilegeChannelSelector(
    selected: PrivilegeState.Backend,
    onSelect: (PrivilegeState.Backend) -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
) {
    var expanded by remember { mutableStateOf(false) }
    val activeUi = privilegeBackendUi(selected)
    val items = remember { PrivilegeState.Backend.entries.map(::privilegeBackendUi) }
    val chevronRotation by animateFloatAsState(
        targetValue = if (expanded) 180f else 0f,
        animationSpec = MaterialTheme.motionScheme.fastSpatialSpec(),
        label = "Privilege split button chevron",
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
                    enabled = enabled,
                    modifier = Modifier.heightIn(min = AppSpacing.minimumTouchTarget),
                ) {
                    Icon(
                        imageVector = dropdownChevronIcon,
                        contentDescription = stringResource(R.string.ui_privilege_switch_desc),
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
                    val isSelected = item.backend == selected
                    SelectableDropdownMenuItem(
                        selected = isSelected,
                        onClick = {
                            onSelect(item.backend)
                            expanded = false
                        },
                        text = { Text(stringResource(item.labelRes)) },
                        supportingText = { Text(stringResource(item.summaryRes)) },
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
                                    imageVector = selectedCheckIcon,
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

private val dropdownChevronIcon = ImageVector.Builder(
    name = "PrivilegeChevron",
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

private val selectedCheckIcon = ImageVector.Builder(
    name = "PrivilegeSelectedCheck",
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

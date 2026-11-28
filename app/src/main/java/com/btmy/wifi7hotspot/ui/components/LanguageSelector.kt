package com.btmy.wifi7hotspot.ui.components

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
import com.btmy.wifi7hotspot.AppLanguage
import com.btmy.wifi7hotspot.R
import com.btmy.wifi7hotspot.ui.theme.AppSpacing

/**
 * Presentation metadata mapping an [AppLanguage.Choice] to localized label and summary resources.
 * 中文：将语言选项 [AppLanguage.Choice] 映射到展示标题与说明字符串资源的视图元数据。
 */
internal data class LanguageChoiceUi(
    val choice: AppLanguage.Choice,
    @param:StringRes val labelRes: Int,
    @param:StringRes val summaryRes: Int,
)

/**
 * Resolves UI label and summary string resources for the given [AppLanguage.Choice].
 * 中文：返回指定语言选项 [AppLanguage.Choice] 对应的标题与说明资源元数据。
 */
internal fun languageChoiceUi(choice: AppLanguage.Choice): LanguageChoiceUi = when (choice) {
    AppLanguage.Choice.SYSTEM -> LanguageChoiceUi(
        choice = AppLanguage.Choice.SYSTEM,
        labelRes = R.string.language_system,
        summaryRes = R.string.ui_language_system_summary,
    )
    AppLanguage.Choice.CHINESE -> LanguageChoiceUi(
        choice = AppLanguage.Choice.CHINESE,
        labelRes = R.string.language_chinese,
        summaryRes = R.string.ui_language_chinese_summary,
    )
    AppLanguage.Choice.ENGLISH -> LanguageChoiceUi(
        choice = AppLanguage.Choice.ENGLISH,
        labelRes = R.string.language_english,
        summaryRes = R.string.ui_language_english_summary,
    )
}

/**
 * Material 3 Expressive language selector built on `SplitButtonLayout` + `DropdownMenuPopup` +
 * `DropdownMenuGroup` + `SelectableDropdownMenuItem`, matching privilege and Wi-Fi generation selectors.
 * 中文：基于 Material 3 Expressive 拆分按钮与下拉菜单的应用语言切换器，交互与权限通道/Wi-Fi 代际选择器一致。
 */
@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
fun LanguageSelector(
    selected: AppLanguage.Choice,
    onSelect: (AppLanguage.Choice) -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
) {
    var expanded by remember { mutableStateOf(false) }
    val activeUi = languageChoiceUi(selected)
    val items = remember { AppLanguage.Choice.entries.map(::languageChoiceUi) }
    val chevronRotation by animateFloatAsState(
        targetValue = if (expanded) 180f else 0f,
        animationSpec = MaterialTheme.motionScheme.fastSpatialSpec(),
        label = "Language split chevron",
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
                        painter = painterResource(R.drawable.ic_language),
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
                        imageVector = languageChevronIcon,
                        contentDescription = stringResource(R.string.ui_language_switch_desc),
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
                    val isSelected = item.choice == selected
                    SelectableDropdownMenuItem(
                        selected = isSelected,
                        onClick = {
                            onSelect(item.choice)
                            expanded = false
                        },
                        text = { Text(stringResource(item.labelRes)) },
                        supportingText = { Text(stringResource(item.summaryRes)) },
                        shapes = MenuDefaults.itemShape(index = index, count = items.size),
                        leadingIcon = {
                            Icon(
                                painter = painterResource(R.drawable.ic_language),
                                contentDescription = null,
                                modifier = Modifier.size(MenuDefaults.LeadingIconSize),
                            )
                        },
                        trailingContent = if (isSelected) {
                            {
                                Icon(
                                    imageVector = languageCheckIcon,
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

private val languageChevronIcon = ImageVector.Builder(
    name = "LanguageChevron",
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

private val languageCheckIcon = ImageVector.Builder(
    name = "LanguageCheck",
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

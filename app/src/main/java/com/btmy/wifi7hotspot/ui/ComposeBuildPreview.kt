package com.btmy.wifi7hotspot.ui

import android.content.res.Configuration
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.tooling.preview.Wallpapers
import com.btmy.wifi7hotspot.R
import com.btmy.wifi7hotspot.ui.components.rememberTactileCardState
import com.btmy.wifi7hotspot.ui.components.tactileCardMotion
import com.btmy.wifi7hotspot.ui.theme.AppSpacing
import com.btmy.wifi7hotspot.ui.theme.AppTheme
import com.btmy.wifi7hotspot.ui.theme.MotionPreference
import com.btmy.wifi7hotspot.ui.theme.tabularNumbers

/**
 * Static token gallery shared by IDE Preview and the isolated `uiPreview` variant.
 * 中文：供 IDE 预览与独立 `uiPreview` 变体共享的静态设计令牌画廊。
 */
@Preview(name = "Brand / light", widthDp = 360, showBackground = true)
@Preview(name = "Brand / dark", widthDp = 360, uiMode = Configuration.UI_MODE_NIGHT_YES)
@Preview(name = "Brand / light / 200%", widthDp = 360, fontScale = 2f)
@Preview(name = "Brand / dark / 200%", widthDp = 360, fontScale = 2f,
    uiMode = Configuration.UI_MODE_NIGHT_YES)
@Composable
internal fun ComposeBuildPreview() {
    AppTheme(dynamicColor = false) { ThemeTokenGallery() }
}

@Preview(name = "Dynamic / light", widthDp = 360, wallpaper = Wallpapers.BLUE_DOMINATED_EXAMPLE)
@Preview(name = "Dynamic / dark", widthDp = 360, wallpaper = Wallpapers.BLUE_DOMINATED_EXAMPLE,
    uiMode = Configuration.UI_MODE_NIGHT_YES)
@Composable
private fun DynamicThemePreview() {
    AppTheme { ThemeTokenGallery() }
}

@Preview(name = "Reduced motion / 200%", widthDp = 360, fontScale = 2f)
@Composable
private fun ReducedMotionPreview() {
    AppTheme(dynamicColor = false, motionPreference = MotionPreference.Reduced) {
        ThemeTokenGallery()
    }
}

/**
 * Renders color, typography, status swatch, and motion-policy design tokens for visual verification.
 * 中文：渲染色彩、排版、语义状态色板与动效策略设计令牌，用于视觉核验。
 */
@Composable
internal fun ThemeTokenGallery(modifier: Modifier = Modifier) {
    val status = AppTheme.statusColors
    Surface(modifier = modifier, color = MaterialTheme.colorScheme.surface) {
        BoxWithConstraints {
            Column(
                modifier = Modifier.verticalScroll(rememberScrollState())
                    .padding(AppSpacing.pagePadding(maxWidth)),
                verticalArrangement = Arrangement.spacedBy(AppSpacing.cardGap),
            ) {
                Text(stringResource(R.string.app_name), style = MaterialTheme.typography.titleLarge)
                Text("主题样本 · 非设备状态", style = MaterialTheme.typography.bodyMedium)
                val sampleTactile = rememberTactileCardState()
                Surface(
                    onClick = {},
                    modifier = Modifier
                        .fillMaxWidth()
                        .tactileCardMotion(sampleTactile),
                    color = MaterialTheme.colorScheme.primaryContainer,
                    contentColor = MaterialTheme.colorScheme.onPrimaryContainer,
                    shape = MaterialTheme.shapes.extraLarge,
                    interactionSource = sampleTactile.interactionSource,
                ) {
                    Column(Modifier.fillMaxWidth().padding(AppSpacing.card),
                        verticalArrangement = Arrangement.spacedBy(AppSpacing.titleGap)) {
                        Text("36 / 160 MHz", style = MaterialTheme.typography.displaySmall.tabularNumbers())
                        Text("数值与单位示例", style = MaterialTheme.typography.bodyMedium)
                    }
                }
                TokenSwatch("示例：运行中", status.successContainer, status.onSuccessContainer)
                TokenSwatch("示例：需要权限", status.warningContainer, status.onWarningContainer)
                TokenSwatch("示例：未知（尚未读取设备）", status.infoContainer, status.onInfoContainer)
                TokenSwatch("示例：应用失败", status.dangerContainer, status.onDangerContainer)
                Text(
                    if (AppTheme.reducedMotion) "动效策略：减少空间运动" else "动效策略：MD3 Expressive",
                    style = MaterialTheme.typography.bodySmall,
                )
            }
        }
    }
}

@Composable
private fun TokenSwatch(label: String, container: Color, onContainer: Color) {
    val tactile = rememberTactileCardState()
    Surface(
        onClick = {},
        modifier = Modifier
            .fillMaxWidth()
            .tactileCardMotion(tactile),
        color = container,
        contentColor = onContainer,
        shape = MaterialTheme.shapes.medium,
        interactionSource = tactile.interactionSource,
    ) {
        Text(label, modifier = Modifier.padding(AppSpacing.card), style = MaterialTheme.typography.bodyLarge)
    }
}

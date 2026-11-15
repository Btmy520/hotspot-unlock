package com.btmy.wifi7hotspot.ui.preview

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Density
import androidx.compose.ui.res.stringResource
import com.btmy.wifi7hotspot.R
import com.btmy.wifi7hotspot.ui.navigation.HotspotApp
import com.btmy.wifi7hotspot.ui.screens.home.SignalState
import com.btmy.wifi7hotspot.ui.ThemeTokenGallery
import com.btmy.wifi7hotspot.ui.theme.AppSpacing
import com.btmy.wifi7hotspot.ui.theme.AppTheme
import com.btmy.wifi7hotspot.ui.theme.MotionPreference

/** Only compiled into uiPreview. Never constructs MainActivity or reads hotspot state.
 * Optional launch extras allow repeatable captures without changing system appearance/font scale:
 * preview_theme=system|light|dark, dynamic_color=true|false, font_200=true|false.
 */
class ThemePreviewActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            var appearance by rememberSaveable {
                mutableStateOf(intent.getStringExtra("preview_theme") ?: "system")
            }
            var dynamicColor by rememberSaveable {
                mutableStateOf(intent.getBooleanExtra("dynamic_color", true))
            }
            var largeFont by rememberSaveable {
                mutableStateOf(intent.getBooleanExtra("font_200", false))
            }
            var showTools by rememberSaveable { mutableStateOf(false) }
            var sampleRoute by rememberSaveable { mutableStateOf(SignalState.Unknown.name) }
            var showTokens by rememberSaveable { mutableStateOf(false) }
            var reducedMotion by rememberSaveable { mutableStateOf(false) }
            val systemDark = isSystemInDarkTheme()
            val darkTheme = when (appearance) {
                "light" -> false
                "dark" -> true
                else -> systemDark
            }
            SideEffect {
                val barStyle = SystemBarStyle.auto(
                    android.graphics.Color.TRANSPARENT,
                    android.graphics.Color.TRANSPARENT,
                    detectDarkMode = { darkTheme },
                )
                enableEdgeToEdge(statusBarStyle = barStyle, navigationBarStyle = barStyle)
            }
            AppTheme(
                darkTheme = darkTheme,
                dynamicColor = dynamicColor,
                motionPreference = if (reducedMotion) MotionPreference.Reduced else MotionPreference.System,
            ) {
                Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.surface) {
                    Column(Modifier.fillMaxSize().safeDrawingPadding()) {
                        TextButton(onClick = { showTools = !showTools }) {
                            Text(stringResource(R.string.ui_layout_preview_tools))
                        }
                        if (showTools) Column(
                            Modifier.padding(horizontal = AppSpacing.page, vertical = AppSpacing.titleGap),
                            verticalArrangement = Arrangement.spacedBy(AppSpacing.titleGap),
                        ) {
                            Text("预览工具 · hotspot unlock", style = MaterialTheme.typography.titleLarge)
                            FlowRow(
                                horizontalArrangement = Arrangement.spacedBy(AppSpacing.titleGap),
                                verticalArrangement = Arrangement.spacedBy(AppSpacing.grid),
                            ) {
                                FilterChip(selected = !showTokens, onClick = { showTokens = false },
                                    label = { Text(stringResource(R.string.ui_preview_shell)) })
                                FilterChip(selected = showTokens, onClick = { showTokens = true },
                                    label = { Text(stringResource(R.string.ui_preview_tokens)) })
                                SignalState.entries.forEach { state ->
                                    FilterChip(selected = sampleRoute == state.name,
                                        onClick = { sampleRoute = state.name },
                                        label = { Text(stringResource(state.label)) })
                                }
                                listOf("system" to "跟随系统", "light" to "浅色", "dark" to "深色")
                                    .forEach { (value, label) ->
                                        FilterChip(
                                            selected = appearance == value,
                                            onClick = { appearance = value },
                                            label = { Text(label) },
                                        )
                                    }
                                FilterChip(selected = dynamicColor, onClick = { dynamicColor = !dynamicColor },
                                    label = { Text("动态取色") })
                                FilterChip(selected = largeFont, onClick = { largeFont = !largeFont },
                                    label = { Text("样本字体 200%") })
                                FilterChip(selected = reducedMotion, onClick = { reducedMotion = !reducedMotion },
                                    label = { Text("减少动效") })
                            }
                            Text(stringResource(R.string.ui_preview_notice), style = MaterialTheme.typography.bodySmall)
                        }
                        val density = LocalDensity.current
                        CompositionLocalProvider(
                            LocalDensity provides Density(
                                density.density,
                                if (largeFont) PreviewFontScale else density.fontScale,
                            ),
                        ) {
                            if (showTokens) ThemeTokenGallery(Modifier.weight(1f))
                            else HotspotApp(Modifier.weight(1f),
                                SignalState.entries.firstOrNull { it.name == sampleRoute } ?: SignalState.Unknown)
                        }
                    }
                }
            }
        }
    }
}

private const val PreviewFontScale = 2f

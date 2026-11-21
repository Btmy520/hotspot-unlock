package com.btmy.wifi7hotspot.ui.preview

import android.content.Context
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Density
import com.btmy.wifi7hotspot.LanguageSettings
import com.btmy.wifi7hotspot.ui.navigation.HotspotApp
import com.btmy.wifi7hotspot.ui.screens.home.SignalState
import com.btmy.wifi7hotspot.ui.theme.AppTheme

/** Only compiled into uiPreview. Never constructs MainActivity or reads hotspot state.
 * Optional launch extras allow repeatable captures without changing system appearance/font scale:
 * preview_theme=system|light|dark, dynamic_color=true|false, font_200=true|false.
 */
class ThemePreviewActivity : ComponentActivity() {
    override fun attachBaseContext(newBase: Context) {
        super.attachBaseContext(LanguageSettings.wrap(newBase))
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            val appearance = intent.getStringExtra("preview_theme") ?: "system"
            val dynamicColor = intent.getBooleanExtra("dynamic_color", true)
            val largeFont = intent.getBooleanExtra("font_200", false)
            var sampleRoute by rememberSaveable { mutableStateOf(SignalState.Idle.name) }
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
            ) {
                Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.surface) {
                    val density = LocalDensity.current
                    CompositionLocalProvider(
                        LocalDensity provides Density(
                            density.density,
                            if (largeFont) PreviewFontScale else density.fontScale,
                        ),
                    ) {
                        val currentSample = SignalState.entries.firstOrNull { it.name == sampleRoute }
                            ?: SignalState.Idle
                        Box(Modifier.fillMaxSize().safeDrawingPadding()) {
                            HotspotApp(
                                modifier = Modifier.fillMaxSize(),
                                sampleState = currentSample,
                                onToggleHotspot = {
                                    val isActive = currentSample == SignalState.Running ||
                                        currentSample == SignalState.Starting
                                    sampleRoute = if (isActive) SignalState.Idle.name
                                    else SignalState.Running.name
                                },
                            )
                        }
                    }
                }
            }
        }
    }
}

private const val PreviewFontScale = 2f

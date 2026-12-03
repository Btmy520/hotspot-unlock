package com.btmy.wifi7hotspot

import android.content.Context
import android.graphics.Color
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
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.toArgb
import com.btmy.wifi7hotspot.ui.navigation.HotspotApp
import com.btmy.wifi7hotspot.ui.screens.profiles.RadioDraftStore
import com.btmy.wifi7hotspot.ui.theme.AppTheme
import com.btmy.wifi7hotspot.ui.theme.UiThemeMode

/**
 * Production Material 3 Expressive Compose launcher Activity wired to the live `ShellUtils` /
 * `wifi7core` hotspot engine, Root/Shizuku privilege channels, and real-time telemetry readback.
 * 中文：生产环境 Material 3 Expressive Compose 主入口 Activity，连接 `ShellUtils`/`wifi7core` 热点引擎、
 * Root/Shizuku 特权通道与实时射频遥测回读。
 */
class ComposeMainActivity : ComponentActivity() {

    private lateinit var controller: HotspotBackendController

    override fun attachBaseContext(newBase: Context) {
        super.attachBaseContext(LanguageSettings.wrap(newBase))
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        controller = HotspotBackendController(this)
        controller.onCreate()

        val initialThemeModeKey = RadioDraftStore.loadUiThemeMode(this).key
        setContent {
            var themeModeKey by rememberSaveable { mutableStateOf(initialThemeModeKey) }
            val activeThemeMode = UiThemeMode.fromKey(themeModeKey)
            val systemDark = isSystemInDarkTheme()
            val darkTheme = activeThemeMode.resolveDarkTheme(systemDark)
            val pureBlackOled = activeThemeMode.isPureBlackOled
            SideEffect {
                val barStyle = SystemBarStyle.auto(
                    Color.TRANSPARENT,
                    Color.TRANSPARENT,
                    detectDarkMode = { darkTheme },
                )
                enableEdgeToEdge(statusBarStyle = barStyle, navigationBarStyle = barStyle)
            }
            AppTheme(
                darkTheme = darkTheme,
                dynamicColor = true,
                pureBlackOled = pureBlackOled,
            ) {
                val surfaceArgb = MaterialTheme.colorScheme.surface.toArgb()
                SideEffect {
                    window.decorView.setBackgroundColor(surfaceArgb)
                }
                Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.surface) {
                    Box(Modifier.fillMaxSize().safeDrawingPadding()) {
                        HotspotApp(
                            modifier = Modifier.fillMaxSize(),
                            liveBindings = controller.buildLiveBindings(),
                            uiThemeMode = activeThemeMode,
                            onSelectUiThemeMode = { mode ->
                                themeModeKey = mode.key
                                RadioDraftStore.saveUiThemeMode(this@ComposeMainActivity, mode)
                            },
                        )
                    }
                }
            }
        }
    }

    override fun onResume() {
        super.onResume()
        controller.onResume()
    }

    override fun onPause() {
        super.onPause()
        controller.onPause()
    }

    override fun onDestroy() {
        super.onDestroy()
        controller.onDestroy()
    }
}

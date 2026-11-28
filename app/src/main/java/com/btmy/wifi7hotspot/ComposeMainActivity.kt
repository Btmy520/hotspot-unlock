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
import androidx.compose.ui.Modifier
import com.btmy.wifi7hotspot.ui.navigation.HotspotApp
import com.btmy.wifi7hotspot.ui.theme.AppTheme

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

        setContent {
            val darkTheme = isSystemInDarkTheme()
            SideEffect {
                val barStyle = SystemBarStyle.auto(
                    Color.TRANSPARENT,
                    Color.TRANSPARENT,
                    detectDarkMode = { darkTheme },
                )
                enableEdgeToEdge(statusBarStyle = barStyle, navigationBarStyle = barStyle)
            }
            AppTheme(darkTheme = darkTheme, dynamicColor = true) {
                Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.surface) {
                    Box(Modifier.fillMaxSize().safeDrawingPadding()) {
                        HotspotApp(
                            modifier = Modifier.fillMaxSize(),
                            liveBindings = controller.buildLiveBindings(),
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

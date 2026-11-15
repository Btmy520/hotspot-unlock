package com.btmy.wifi7hotspot.ui.navigation

import android.content.res.Configuration
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Card
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationRail
import androidx.compose.material3.NavigationRailItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.path
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.tooling.preview.Preview
import com.btmy.wifi7hotspot.R
import com.btmy.wifi7hotspot.ui.theme.AppSpacing
import com.btmy.wifi7hotspot.ui.theme.AppTheme
import com.btmy.wifi7hotspot.ui.screens.home.HomeSampleGallery
import com.btmy.wifi7hotspot.ui.screens.home.HomeScreen
import com.btmy.wifi7hotspot.ui.screens.home.HomeSample
import com.btmy.wifi7hotspot.ui.screens.home.SignalState

private enum class Destination(val label: Int, val description: Int) {
    Home(R.string.ui_nav_home, R.string.ui_home_placeholder),
    Radio(R.string.ui_nav_radio, R.string.ui_radio_placeholder),
    Diagnostics(R.string.ui_nav_diagnostics, R.string.ui_diagnostics_placeholder),
}

/** Navigation shell with static UI-03 Home samples. No privilege queries, polling, configuration drafts or control commands. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun HotspotApp(modifier: Modifier = Modifier, sampleState: SignalState = SignalState.Unknown) {
    HomeScreen(
        HomeSample.forState(sampleState),
        modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(AppSpacing.page),
    )
}

/** Alternative navigation retained for later information-architecture decisions. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun NavigationShellPreview(modifier: Modifier = Modifier) {
    // Stable route key survives Activity recreation and compact/expanded layout changes.
    var route by rememberSaveable { mutableStateOf(Destination.Home.name) }
    val selected = Destination.entries.firstOrNull { it.name == route } ?: Destination.Home
    BoxWithConstraints(modifier.fillMaxSize()) {
        val wide = maxWidth >= AppSpacing.railBreakpoint
        val pagePadding = AppSpacing.pagePadding(maxWidth)
        Row(Modifier.fillMaxSize()) {
            if (wide) {
                NavigationRail {
                    Destination.entries.forEach { destination ->
                        NavigationRailItem(
                            selected = selected == destination,
                            onClick = { route = destination.name },
                            icon = { DestinationIcon(destination) },
                            label = { Text(stringResource(destination.label)) },
                            alwaysShowLabel = true,
                        )
                    }
                }
            }
            Scaffold(
                modifier = Modifier.weight(1f),
                // Rail handles its own insets; the content scaffold owns the remaining area.
                topBar = {
                    TopAppBar(title = {
                        Text(stringResource(if (selected == Destination.Home) R.string.app_name else selected.label))
                    })
                },
                bottomBar = {
                    if (!wide) {
                        NavigationBar {
                            Destination.entries.forEach { destination ->
                                NavigationBarItem(
                                    selected = selected == destination,
                                    onClick = { route = destination.name },
                                    icon = { DestinationIcon(destination) },
                                    label = { Text(stringResource(destination.label)) },
                                    alwaysShowLabel = true,
                                )
                            }
                        }
                    }
                },
            ) { innerPadding ->
                Column(
                    Modifier.fillMaxSize()
                        .padding(innerPadding)
                        .consumeWindowInsets(innerPadding)
                        .verticalScroll(rememberScrollState())
                        .padding(horizontal = pagePadding, vertical = AppSpacing.page),
                    verticalArrangement = Arrangement.spacedBy(AppSpacing.group),
                ) {
                    Text(stringResource(selected.label), style = MaterialTheme.typography.headlineSmall)
                    if (selected == Destination.Home) {
                        HomeSampleGallery()
                    } else Card {
                        Column(
                            Modifier.padding(AppSpacing.card),
                            verticalArrangement = Arrangement.spacedBy(AppSpacing.titleGap),
                        ) {
                            Text(stringResource(R.string.ui_placeholder_title), style = MaterialTheme.typography.titleMedium)
                            Text(stringResource(selected.description), style = MaterialTheme.typography.bodyLarge)
                        }
                    }
                    Text(
                        stringResource(R.string.ui_preview_notice),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        }
    }
}

@Composable
private fun DestinationIcon(destination: Destination) {
    Icon(
        imageVector = navigationIcons.getValue(destination),
        contentDescription = null, // Navigation item's visible label supplies its accessible name.
        modifier = Modifier.size(AppSpacing.icon),
    )
}

// Original line symbols on a 24-unit vector grid. Rendered color comes from the M3 Icon role.
private val navigationIcons = Destination.entries.associateWith { destination ->
    ImageVector.Builder(
        name = destination.name,
        defaultWidth = AppSpacing.icon,
        defaultHeight = AppSpacing.icon,
        viewportWidth = 24f,
        viewportHeight = 24f,
    ).apply {
        path(stroke = SolidColor(Color.Black), strokeLineWidth = 2f) {
            when (destination) {
                Destination.Home -> {
                    moveTo(3f, 10f); lineTo(12f, 3f); lineTo(21f, 10f)
                    moveTo(6f, 9f); lineTo(6f, 21f); lineTo(18f, 21f); lineTo(18f, 9f)
                    moveTo(10f, 21f); lineTo(10f, 15f); lineTo(14f, 15f); lineTo(14f, 21f)
                }
                Destination.Radio -> {
                    moveTo(4f, 19f); lineTo(4f, 14f)
                    moveTo(9f, 19f); lineTo(9f, 10f)
                    moveTo(14f, 19f); lineTo(14f, 6f)
                    moveTo(19f, 19f); lineTo(19f, 3f)
                }
                Destination.Diagnostics -> {
                    moveTo(3f, 12f); lineTo(7f, 12f); lineTo(10f, 5f)
                    lineTo(14f, 19f); lineTo(17f, 12f); lineTo(21f, 12f)
                }
            }
        }
    }.build()
}

@Preview(name = "Navigation / phone", widthDp = 360, heightDp = 800)
@Preview(name = "Navigation / dark / 200%", widthDp = 360, heightDp = 800,
    fontScale = 2f, uiMode = Configuration.UI_MODE_NIGHT_YES)
@Preview(name = "Navigation / rail", widthDp = 840, heightDp = 600)
@Composable
private fun NavigationPreview() {
    AppTheme(dynamicColor = false) { HotspotApp() }
}

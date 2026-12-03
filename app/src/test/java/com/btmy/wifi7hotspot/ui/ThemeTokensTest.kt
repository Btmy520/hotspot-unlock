package com.btmy.wifi7hotspot.ui

import androidx.compose.animation.core.SnapSpec
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.MotionScheme
import androidx.compose.material3.Typography
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.TextUnitType
import androidx.compose.ui.unit.dp
import com.btmy.wifi7hotspot.ui.components.tactileCardScale
import com.btmy.wifi7hotspot.ui.theme.AppPillShape
import com.btmy.wifi7hotspot.ui.theme.AppShapes
import com.btmy.wifi7hotspot.ui.theme.AppSpacing
import com.btmy.wifi7hotspot.ui.theme.AppTypography
import com.btmy.wifi7hotspot.ui.theme.BrandDarkColors
import com.btmy.wifi7hotspot.ui.theme.BrandLightColors
import com.btmy.wifi7hotspot.ui.theme.BrandShapes
import com.btmy.wifi7hotspot.ui.theme.ContinuousCornerShape
import com.btmy.wifi7hotspot.ui.theme.MotionPolicy
import com.btmy.wifi7hotspot.ui.theme.MotionPreference
import com.btmy.wifi7hotspot.ui.theme.MotionStyle
import com.btmy.wifi7hotspot.ui.theme.UiDockStyle
import com.btmy.wifi7hotspot.ui.theme.UiLayoutMode
import com.btmy.wifi7hotspot.ui.theme.UiThemeMode
import com.btmy.wifi7hotspot.ui.theme.WindowWidthClass
import com.btmy.wifi7hotspot.ui.theme.motionPolicy
import com.btmy.wifi7hotspot.ui.theme.oledPureBlackColorScheme
import com.btmy.wifi7hotspot.ui.theme.scheme
import com.btmy.wifi7hotspot.ui.theme.selectColorScheme
import com.btmy.wifi7hotspot.ui.theme.statusColors
import com.btmy.wifi7hotspot.ui.theme.tabularNumbers
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

/** Host checks for actual color roles and policy. These do not claim rendered/OS accessibility. */
class ThemeTokensTest {
    private fun assertContrast(name: String, foreground: Color, background: Color) {
        assertEquals("$name foreground must be opaque", 1f, foreground.alpha, 0f)
        assertEquals("$name background must be opaque", 1f, background.alpha, 0f)
        val luminances = listOf(foreground.luminance(), background.luminance()).sorted()
        val ratio = (luminances[1] + 0.05f) / (luminances[0] + 0.05f)
        println("contrast $name = $ratio")
        assertTrue("$name contrast $ratio < 4.5:1", ratio >= 4.5f)
    }

    private fun verifyScheme(name: String, scheme: ColorScheme) {
        val pairs = listOf(
            "primary" to (scheme.onPrimary to scheme.primary),
            "primaryContainer" to (scheme.onPrimaryContainer to scheme.primaryContainer),
            "secondary" to (scheme.onSecondary to scheme.secondary),
            "secondaryContainer" to (scheme.onSecondaryContainer to scheme.secondaryContainer),
            "tertiary" to (scheme.onTertiary to scheme.tertiary),
            "tertiaryContainer" to (scheme.onTertiaryContainer to scheme.tertiaryContainer),
            "error" to (scheme.onError to scheme.error),
            "errorContainer" to (scheme.onErrorContainer to scheme.errorContainer),
            "inverseSurface" to (scheme.inverseOnSurface to scheme.inverseSurface),
            "surfaceVariant" to (scheme.onSurfaceVariant to scheme.surfaceVariant),
        )
        pairs.forEach { (role, colors) -> assertContrast("$name/$role", colors.first, colors.second) }
        listOf(scheme.surface, scheme.surfaceBright, scheme.surfaceDim,
            scheme.surfaceContainerLowest, scheme.surfaceContainerLow, scheme.surfaceContainer,
            scheme.surfaceContainerHigh, scheme.surfaceContainerHighest).forEachIndexed { i, surface ->
            assertContrast("$name/surface$i", scheme.onSurface, surface)
            assertContrast("$name/surfaceVariantText$i", scheme.onSurfaceVariant, surface)
        }
        listOf(
            Triple(scheme.onPrimaryFixed, scheme.onPrimaryFixedVariant, listOf(scheme.primaryFixed, scheme.primaryFixedDim)),
            Triple(scheme.onSecondaryFixed, scheme.onSecondaryFixedVariant, listOf(scheme.secondaryFixed, scheme.secondaryFixedDim)),
            Triple(scheme.onTertiaryFixed, scheme.onTertiaryFixedVariant, listOf(scheme.tertiaryFixed, scheme.tertiaryFixedDim)),
        ).forEachIndexed { i, (onFixed, onVariant, backgrounds) ->
            backgrounds.forEachIndexed { j, bg ->
                assertContrast("$name/fixed$i/$j", onFixed, bg)
                assertContrast("$name/fixedVariant$i/$j", onVariant, bg)
            }
        }
    }

    @Test fun fallbackTextRolesMeetContrastInBothModes() {
        verifyScheme("light", BrandLightColors)
        verifyScheme("dark", BrandDarkColors)
    }

    @Test fun semanticTextRolesMeetContrastInBothModes() {
        listOf(false to BrandLightColors, true to BrandDarkColors).forEach { (dark, scheme) ->
            val s = statusColors(dark, scheme)
            listOf(
                "success" to (s.onSuccess to s.success),
                "successContainer" to (s.onSuccessContainer to s.successContainer),
                "warning" to (s.onWarning to s.warning),
                "warningContainer" to (s.onWarningContainer to s.warningContainer),
                "info" to (s.onInfo to s.info),
                "infoContainer" to (s.onInfoContainer to s.infoContainer),
                "danger" to (s.onDanger to s.danger),
                "dangerContainer" to (s.onDangerContainer to s.dangerContainer),
                "successOnCard" to (s.success to scheme.surfaceContainer),
                "dangerOnCard" to (s.danger to scheme.surfaceContainer),
                "infoOnCard" to (s.info to scheme.surfaceContainer),
                "primaryOnCard" to (scheme.primary to scheme.surfaceContainer),
            ).forEach { (role, colors) -> assertContrast("status/$dark/$role", colors.first, colors.second) }
        }
    }

    @Test fun m3ShapesUseStandardRoundedAndBrandShapesIsolateContinuousCorners() {
        listOf(
            AppShapes.extraSmall, AppShapes.small, AppShapes.medium,
            AppShapes.large, AppShapes.extraLarge, AppShapes.extraExtraLarge,
        ).forEach { shape ->
            assertTrue("M3 token should stay RoundedCornerShape, got $shape", shape is RoundedCornerShape)
        }
        assertEquals(ContinuousCornerShape(28.dp), BrandShapes.hero)
        assertEquals(ContinuousCornerShape(24.dp), BrandShapes.card)
        assertEquals(AppPillShape, BrandShapes.dockIndicator)
    }

    @Test fun semanticAliasesTrackActiveDynamicRoles() {
        // Deliberately use a different scheme: aliases must not retain the brand error/neutral roles.
        val active = BrandLightColors.copy(
            error = Color.Black, onError = Color.White,
            errorContainer = Color.White, onErrorContainer = Color.Black,
            onSurfaceVariant = Color.Black, surface = Color.White,
            surfaceContainerHigh = Color.White, onSurface = Color.Black,
        )
        val status = statusColors(false, active)
        assertEquals(active.error, status.danger)
        assertEquals(active.onError, status.onDanger)
        assertEquals(active.errorContainer, status.dangerContainer)
        assertEquals(active.onErrorContainer, status.onDangerContainer)
        assertEquals(active.onSurfaceVariant, status.info)
        assertEquals(active.surface, status.onInfo)
        assertEquals(active.surfaceContainerHigh, status.infoContainer)
        assertEquals(active.onSurface, status.onInfoContainer)
    }

    @Test fun dynamicColorWinsAndFallbackDoesNotQueryAndroid() {
        for (dark in listOf(false, true)) {
            val expected = if (dark) BrandDarkColors else BrandLightColors
            assertSame(expected, selectColorScheme(dark, false) { error("Must stay lazy") })
            val wallpaper = expected.copy(primary = Color.Magenta)
            var calls = 0
            val selected = selectColorScheme(dark, true) {
                calls++
                assertEquals(dark, it)
                wallpaper
            }
            assertSame(wallpaper, selected)
            assertEquals(1, calls)
        }
    }

    @Test fun motionNeverOverridesDisabledOsAnimations() {
        for (preference in MotionPreference.entries) {
            for (style in MotionStyle.entries) {
                assertEquals(MotionPolicy.Disabled, motionPolicy(preference, style, 0f))
            }
        }
        assertEquals(MotionPolicy.Reduced, motionPolicy(MotionPreference.Reduced, MotionStyle.Expressive, 1f))
        assertEquals(MotionPolicy.Reduced, motionPolicy(MotionPreference.Reduced, MotionStyle.Standard, 1f))
        assertEquals(MotionPolicy.Standard, motionPolicy(MotionPreference.System, MotionStyle.Standard, 1f))
        assertEquals(MotionPolicy.Expressive, motionPolicy(MotionPreference.System, MotionStyle.Expressive, 0.5f))
        assertEquals(MotionPolicy.Expressive, motionPolicy(MotionPreference.System, MotionStyle.Expressive, 2f))
    }

    @Test fun reducedMotionRemovesSpatialAnimationAndRetainsStandardEffects() {
        val reduced = MotionPolicy.Reduced.scheme()
        assertTrue(reduced.defaultSpatialSpec<Float>() is SnapSpec)
        assertTrue(reduced.fastSpatialSpec<Float>() is SnapSpec)
        assertTrue(reduced.slowSpatialSpec<Float>() is SnapSpec)
        assertSame(MotionScheme.standard().defaultEffectsSpec<Float>(), reduced.defaultEffectsSpec<Float>())
        assertSame(MotionScheme.standard().fastEffectsSpec<Float>(), reduced.fastEffectsSpec<Float>())
        assertSame(MotionScheme.standard().slowEffectsSpec<Float>(), reduced.slowEffectsSpec<Float>())
        val disabled = MotionPolicy.Disabled.scheme()
        assertTrue(disabled.defaultEffectsSpec<Float>() is SnapSpec)
        assertTrue(disabled.fastEffectsSpec<Float>() is SnapSpec)
        assertTrue(disabled.slowEffectsSpec<Float>() is SnapSpec)
    }

    @Test fun typeScaleStaysScalableAndTabularMetricsPreserveTypeStyle() {
        val t: Typography = AppTypography
        val styles = listOf(t.displayLarge, t.displayMedium, t.displaySmall,
            t.headlineLarge, t.headlineMedium, t.headlineSmall, t.titleLarge, t.titleMedium,
            t.titleSmall, t.bodyLarge, t.bodyMedium, t.bodySmall,
            t.labelLarge, t.labelMedium, t.labelSmall)
        styles.forEach { style ->
            assertEquals(TextUnitType.Sp, style.fontSize.type)
            assertTrue("Text below 11sp", style.fontSize.value >= 11f)
            assertEquals(FontFamily.SansSerif, style.fontFamily)
            assertEquals(style.copy(fontFeatureSettings = "tnum"), style.tabularNumbers())
        }
    }

    @Test fun tactileCardScaleNormalizesPressDepthAcrossCardSizes() {
        // Resting or zero-size surfaces remain unscaled.
        assertEquals(1f, tactileCardScale(0f, 360f, 360f, 4.5f), 0f)
        assertEquals(1f, tactileCardScale(1f, 0f, 100f, 4.5f), 0f)
        assertEquals(1f, tactileCardScale(1f, 100f, 0f, 4.5f), 0f)

        // Compact MetricTile clamps at 4.2% max reduction (0.958f).
        val tileScale = tactileCardScale(1f, 165f, 100f, 4.5f)
        assertEquals(0.958f, tileScale, 0.0001f)

        // Wide DeviceHeader / Hero cards use proportional inset (~4.5dp/edge -> ~0.975f).
        val headerScale = tactileCardScale(1f, 360f, 82f, 4.5f)
        assertEquals(0.975f, headerScale, 0.0001f)
        assertTrue(headerScale > tileScale)

        // Very tall cards clamp at 1.8% min reduction (0.982f) so press always remains palpable.
        val tallScale = tactileCardScale(1f, 360f, 900f, 4.5f)
        assertEquals(0.982f, tallScale, 0.0001f)

        // Negative progress from expressive spring rebound gently settles above 1f.
        assertTrue(tactileCardScale(-0.1f, 360f, 360f, 4.5f) > 1f)
    }

    @Test fun responsiveWindowClassesAdaptPhonesFoldablesAndTablets() {
        // Foldable cover screens and standard phones stay Compact with bottom dock + single column.
        assertEquals(WindowWidthClass.Compact, AppSpacing.windowWidthClass(340.dp))
        assertEquals(WindowWidthClass.Compact, AppSpacing.windowWidthClass(412.dp))
        assertFalse(AppSpacing.usesNavigationRail(599.dp))
        assertEquals(AppSpacing.page, AppSpacing.pagePadding(599.dp))

        // Unfolded portrait/square foldables switch to compact Navigation Rail with wider margins.
        assertEquals(WindowWidthClass.Medium, AppSpacing.windowWidthClass(600.dp))
        assertEquals(WindowWidthClass.Medium, AppSpacing.windowWidthClass(720.dp))
        assertTrue(AppSpacing.usesNavigationRail(600.dp))
        assertFalse(AppSpacing.usesExtendedRail(839.dp))
        assertEquals(AppSpacing.pageWide, AppSpacing.pagePadding(600.dp))

        // Landscape foldables and tablets enter Expanded width class; large tablets extend the rail.
        assertEquals(WindowWidthClass.Expanded, AppSpacing.windowWidthClass(840.dp))
        assertFalse(AppSpacing.usesExtendedRail(1039.dp))
        assertTrue(AppSpacing.usesExtendedRail(1040.dp))

        // Two-pane content activates only when inner content width is wide enough AND font scale < 1.5x.
        assertFalse(AppSpacing.usesTwoPaneContent(679.dp, fontScale = 1f))
        assertTrue(AppSpacing.usesTwoPaneContent(680.dp, fontScale = 1f))
        assertTrue(AppSpacing.usesTwoPaneContent(900.dp, fontScale = 1.3f))
        assertFalse(AppSpacing.usesTwoPaneContent(900.dp, fontScale = 1.5f))
        assertFalse(AppSpacing.usesTwoPaneContent(1200.dp, fontScale = 2.0f))

        // Explicit UI layout preview presets let slab phones test foldable & tablet modes interactively.
        assertTrue(AppSpacing.usesNavigationRail(412.dp, UiLayoutMode.FOLDABLE))
        assertFalse(AppSpacing.usesExtendedRail(412.dp, UiLayoutMode.FOLDABLE))
        assertTrue(AppSpacing.usesNavigationRail(412.dp, UiLayoutMode.TABLET))
        assertTrue(AppSpacing.usesExtendedRail(412.dp, UiLayoutMode.TABLET))
        assertFalse(AppSpacing.usesNavigationRail(1200.dp, UiLayoutMode.PHONE))
        assertFalse(AppSpacing.usesTwoPaneContent(1000.dp, fontScale = 1f, mode = UiLayoutMode.PHONE))
        assertEquals(1f, AppSpacing.previewDensityScale(412.dp, UiLayoutMode.AUTO), 0f)
        assertEquals(412f / 860f, AppSpacing.previewDensityScale(412.dp, UiLayoutMode.FOLDABLE), 0.001f)
        assertEquals(412f / 1120f, AppSpacing.previewDensityScale(412.dp, UiLayoutMode.TABLET), 0.001f)
        assertEquals(1f, AppSpacing.previewDensityScale(1280.dp, UiLayoutMode.TABLET), 0f)
    }

    @Test fun dockStylesAndArcGeometryMaintainNonOverlappingThumbTargets() {
        assertEquals(UiDockStyle.ARC, UiDockStyle.fromKey(null))
        assertEquals(UiDockStyle.CLASSIC, UiDockStyle.fromKey("classic"))
        assertEquals(UiDockStyle.ARC, UiDockStyle.fromKey("arc"))
        assertEquals(UiDockStyle.CLASSIC, UiDockStyle.fromKey("unknown", defaultStyle = UiDockStyle.CLASSIC))

        val a0 = AppSpacing.arcDockItemAngleDegrees(0, 3)
        val a1 = AppSpacing.arcDockItemAngleDegrees(1, 3)
        val a2 = AppSpacing.arcDockItemAngleDegrees(2, 3)
        assertEquals(180f, a0, 0f)
        assertEquals(225f, a1, 0f)
        assertEquals(270f, a2, 0f)

        // Adjacent 62dp polygon buttons on the 102dp orbit must have > 14dp open air gap.
        val r = AppSpacing.arcDockOrbitRadius.value
        val satDia = AppSpacing.arcDockSatelliteSize.value
        val chord01 = 2f * r * kotlin.math.sin(Math.toRadians(((a1 - a0) / 2f).toDouble())).toFloat()
        assertTrue(
            "Separate polygon buttons must not overlap (chord=$chord01 dp vs dia=$satDia dp)",
            chord01 - satDia >= 14f,
        )

        // Satellite inner perimeter must maintain >= 25dp open clearance from the 40dp Start button.
        val innerEdgeRadius = r - (satDia / 2f)
        val fabRadius = AppSpacing.arcDockFabSize.value / 2f
        assertTrue(
            "Satellite inner edge ($innerEdgeRadius dp) must clear ${fabRadius}dp FAB",
            innerEdgeRadius - fabRadius >= 25f,
        )
    }

    @Test fun oledPureBlackSchemeUsesTrueBlackSurfacesAndMeetsContrast() {
        assertEquals(UiThemeMode.SYSTEM, UiThemeMode.fromKey(null))
        assertEquals(UiThemeMode.OLED, UiThemeMode.fromKey("oled"))
        assertTrue(UiThemeMode.OLED.resolveDarkTheme(systemDarkTheme = false))
        assertTrue(UiThemeMode.OLED.isPureBlackOled)
        assertFalse(UiThemeMode.DARK.isPureBlackOled)
        assertFalse(UiThemeMode.LIGHT.resolveDarkTheme(systemDarkTheme = true))

        val oledBrand = selectColorScheme(darkTheme = true, dynamicColor = false, pureBlackOled = true) {
            error("Brand fallback must stay lazy")
        }
        assertEquals(Color.Black, oledBrand.background)
        assertEquals(Color.Black, oledBrand.surface)
        assertEquals(Color.Black, oledBrand.surfaceDim)
        assertEquals(Color.Black, oledBrand.surfaceContainerLowest)
        assertTrue(oledBrand.surfaceContainer.luminance() > 0f)
        assertTrue(oledBrand.surfaceContainerHigh.luminance() > oledBrand.surfaceContainer.luminance())
        verifyScheme("oled-dark", oledBrand)

        // Dynamic wallpaper accent color survives OLED pure-black surface remapping.
        val dynamicWallpaper = BrandDarkColors.copy(primary = Color(0xFFA8C7FA))
        val oledDynamic = selectColorScheme(darkTheme = true, dynamicColor = true, pureBlackOled = true) {
            dynamicWallpaper
        }
        val expectedOledDynamic = oledPureBlackColorScheme(dynamicWallpaper)
        assertEquals(Color.Black, oledDynamic.background)
        assertEquals(Color.Black, oledDynamic.surface)
        assertEquals(Color.Black, oledDynamic.surfaceContainerLowest)
        assertEquals(Color(0xFFA8C7FA), oledDynamic.primary)
        assertEquals(expectedOledDynamic.surfaceContainer, oledDynamic.surfaceContainer)
        assertEquals(expectedOledDynamic.surfaceContainerHigh, oledDynamic.surfaceContainerHigh)
    }
}

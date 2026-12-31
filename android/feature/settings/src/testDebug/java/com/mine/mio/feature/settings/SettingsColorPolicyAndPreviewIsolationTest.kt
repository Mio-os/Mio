package com.mine.mio.feature.settings

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PixelMap
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.graphics.toPixelMap
import androidx.datastore.core.okio.OkioStorage
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.datastore.preferences.core.PreferencesSerializer
import com.mine.mio.core.color.AndroidColorCatalogFacade
import com.mine.mio.core.color.AndroidColorSource
import com.mine.mio.core.color.preset.ClaudePreset
import com.mine.mio.core.color.preset.IndigoPreset
import com.mine.mio.core.datastore.PreferenceSettingsDataStore
import com.mine.mio.core.datastore.SettingsDataStore
import com.mine.mio.core.designsystem.theme.ColorSchemeArgbSize
import com.mine.mio.core.designsystem.theme.ProvideMioStyleHost
import com.mine.mio.core.designsystem.theme.style.ColorSpec
import com.mine.mio.core.designsystem.theme.style.FillSpec
import com.mine.mio.core.designsystem.theme.style.LocalMioStyleKit
import com.mine.mio.core.designsystem.theme.style.StylePackRegistry
import com.mine.mio.core.designsystem.theme.style.StyleSystemBootstrap
import com.mine.mio.core.designsystem.theme.style.SurfaceSlot
import com.mine.mio.core.designsystem.theme.style.SurfaceSpec
import com.mine.mio.core.designsystem.theme.style.SurfaceSpecPack
import com.mine.mio.core.designsystem.theme.style.packs.MioBuiltInStylePacks
import com.mine.mio.core.designsystem.theme.style.packs.debug.DebugStylePackController
import com.mine.mio.core.designsystem.theme.style.packs.debug.DevEinkPack
import com.mine.mio.core.designsystem.theme.style.packs.neumorphism.NeumorphismPack
import com.mine.mio.core.designsystem.theme.style.packs.original.MioOriginalPack
import com.mine.mio.core.designsystem.theme.textColors
import com.mine.mio.core.model.ColorMode
import com.mine.mio.core.model.CustomTheme
import com.mine.mio.core.model.EffectSettings
import com.mine.mio.core.model.ThemeColorMode
import com.mine.mio.core.model.ThemeSettings
import com.mine.mio.core.model.newCustomThemeTemplate
import com.mine.mio.core.repository.SettingsRepositoryImpl
import com.mine.mio.feature.settings.component.CustomThemeList
import com.mine.mio.feature.settings.component.StyleKitWireframeCard
import java.io.File
import java.util.concurrent.atomic.AtomicReference
import kotlin.math.max
import kotlin.math.min
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import okio.FileSystem
import okio.Path.Companion.toOkioPath
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * T-A11（Task A4 前置测试题，仅 Debug 变体编译，遵守 S7b）：
 * 1. 激活 `DevEinkPack`（`ColorPolicy.Locked`）与 `NeumorphismPack`（`ColorPolicy.AccentAndTint`）时，
 *    外观设置页与主题配置页展示对应 `ColorPolicy` 非破坏性提示条（`MioOriginalPack` 不展示）；
 * 2. `Locked` 下预设配色仍可点击并经真实 `OkioStorage` `DataStore` 无损持久化；
 * 3. `DevEinkPack` 激活期间，其他风格包（如 `MioOriginalPack`）缩略 `PreviewCard` 经 `ColorCatalogFacade`
 *    获取真实彩色 `BaseColorInput`（不再受 E-Ink 黑白污染）；
 * 4. `DevEinkPack` 激活期间，48 槽主题编辑器预览区展示正在编辑的真实彩色。
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], qualifiers = "w412dp-h1200dp-xhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class SettingsColorPolicyAndPreviewIsolationTest {

    @get:Rule
    val tempDir = TemporaryFolder()

    @get:Rule
    val compose = createComposeRule()

    @Before
    fun setUp() {
        StyleSystemBootstrap.resetForTest()
        StyleSystemBootstrap.initialize(
            colorSource = AndroidColorSource,
            colorCatalog = AndroidColorCatalogFacade,
            devController = MioBuiltInStylePacks.devController(),
            primaryPackId = MioBuiltInStylePacks.PRIMARY_PACK_ID,
            builtInPacks = MioBuiltInStylePacks.builtIn,
        )
        DebugStylePackController.setEnabled(true)
    }

    @After
    fun tearDown() {
        DebugStylePackController.setEnabled(false)
        StyleSystemBootstrap.resetForTest()
    }

    @Test
    fun tA11_lockedDevEinkShowsBannerPersistsColorViaOkioDataStoreAndKeepsOtherPreviewCardsColorful() {
        val dsScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        val settingsFile = File(tempDir.newFolder("settings_ds"), "settings.preferences_pb")
        val prefFile = File(tempDir.newFolder("pref_ds"), "pref.preferences_pb")
        val settingsStore = PreferenceDataStoreFactory.create(
            storage = OkioStorage(FileSystem.SYSTEM, PreferencesSerializer) { settingsFile.toOkioPath() },
            scope = dsScope,
        )
        val prefStore = PreferenceDataStoreFactory.create(
            storage = OkioStorage(FileSystem.SYSTEM, PreferencesSerializer) { prefFile.toOkioPath() },
            scope = dsScope,
        )
        val mirror = InMemorySyncMirrorPrefs()
        val settingsDs = SettingsDataStore(settingsStore, mirror)
        val prefDs = PreferenceSettingsDataStore(prefStore, mirror)
        val repo = SettingsRepositoryImpl(settingsDs, prefDs)
        val viewModel = SettingsViewModel(
            settingsRepository = repo,
            colorCatalog = AndroidColorCatalogFacade,
            devStylePackController = DebugStylePackController,
        )
        val persistedThemeId = AtomicReference(ClaudePreset.id)
        val collectJob = dsScope.launch {
            settingsDs.themeSettings.collect { persistedThemeId.set(it.themeId) }
        }

        var activeStyleKitId by mutableStateOf(DevEinkPack.id)
        var showThemeConfig by mutableStateOf(false)

        try {
            compose.setContent {
                ProvideMioStyleHost(
                    themeSettings = ThemeSettings(colorMode = ColorMode.Light, themeId = ClaudePreset.id),
                    effectSettings = EffectSettings(styleKitId = activeStyleKitId),
                    isDark = false,
                ) {
                    if (showThemeConfig) {
                        SettingsThemeConfigScreen(viewModel = viewModel, onBack = {})
                    } else {
                        PreferenceVisualScreen(
                            viewModel = viewModel,
                            onBack = {},
                            onThemeConfigClick = { showThemeConfig = true },
                        )
                    }
                }
            }
            compose.waitForIdle()

            // ① Locked（DevEinkPack）下外观设置页展示 Locked 非破坏性提示条
            compose.onNodeWithTag("color_policy_banner_locked").performScrollTo().assertIsDisplayed()
            compose.onNodeWithTag("color_policy_banner_accent_and_tint").assertDoesNotExist()

            // ③ DevEinkPack 激活期间，MioOriginalPack 缩略卡必须仍为真实彩色（零 E-Ink 黑白污染）
            val originalCardPixels = compose
                .onNodeWithTag("style_preview_card_${MioOriginalPack.id}")
                .performScrollTo()
                .captureToImage()
                .toPixelMap()
            val chromaticPixelCount = countChromaticPixels(originalCardPixels, minChroma = 0.08f)
            assertTrue(
                "MioOriginalPack PreviewCard under DevEinkPack must render chromatic user theme colors (got $chromaticPixelCount chromatic pixels)",
                chromaticPixelCount > 40,
            )

            // 切到 NeumorphismPack（AccentAndTint）验证 AccentAndTint 提示条
            compose.runOnIdle { activeStyleKitId = NeumorphismPack.id }
            compose.waitForIdle()
            compose.onNodeWithTag("color_policy_banner_accent_and_tint").performScrollTo().assertIsDisplayed()
            compose.onNodeWithTag("color_policy_banner_locked").assertDoesNotExist()

            // 切到 MioOriginalPack（Full）验证无提示条
            compose.runOnIdle { activeStyleKitId = MioOriginalPack.id }
            compose.waitForIdle()
            compose.onNodeWithTag("color_policy_banner_accent_and_tint").assertDoesNotExist()
            compose.onNodeWithTag("color_policy_banner_locked").assertDoesNotExist()

            // ② 切回 DevEinkPack（Locked）并进入主题配置页：提示条在场，且预设配色仍可点击并经真实 OkioStorage DataStore 持久化
            compose.runOnIdle {
                activeStyleKitId = DevEinkPack.id
                showThemeConfig = true
            }
            compose.waitForIdle()
            compose.onNodeWithTag("color_policy_banner_locked").assertIsDisplayed()

            val indigoLabel = RuntimeEnvironment.getApplication().getString(IndigoPreset.nameResId)
            compose.onNodeWithText(indigoLabel).performScrollTo().assertIsDisplayed().performClick()
            compose.waitForIdle()
            val deadline = System.currentTimeMillis() + 5_000L
            while (persistedThemeId.get() != IndigoPreset.id && System.currentTimeMillis() < deadline) {
                compose.waitForIdle()
                Thread.sleep(25L)
            }
            assertEquals(
                "Selecting preset under Locked DevEinkPack must persist to real OkioStorage DataStore " +
                    "(persisted=${persistedThemeId.get()}, uiState=${viewModel.uiState.value.themeId}, " +
                    "snapshot=${settingsDs.themeSettingsSnapshot().themeId})",
                IndigoPreset.id,
                persistedThemeId.get(),
            )
        } finally {
            collectJob.cancel()
            dsScope.cancel()
        }
    }

    @Test
    fun tA11_themeEditorPreviewRendersEditedChromaticColorsUnderLockedDevEink() {
        val vibrantCustom = AndroidColorCatalogFacade.bakeCustomTheme(
            newCustomThemeTemplate(ThemeColorMode.One).copy(
                id = "custom_vibrant_ta11",
                name = "霓虹粉",
                seedColorsArgb = listOf(0xFFFF2E93L),
            ),
        )
        var activePackId: String? = null

        compose.setContent {
            ProvideMioStyleHost(
                themeSettings = ThemeSettings(colorMode = ColorMode.Light, themeId = ClaudePreset.id),
                effectSettings = EffectSettings(styleKitId = DevEinkPack.id),
                isDark = false,
            ) {
                activePackId = LocalMioStyleKit.current.id
                SettingsThemeEditScreenContent(
                    state = SettingsThemeEditUiState(draft = vibrantCustom),
                    colorCatalog = AndroidColorCatalogFacade,
                )
            }
        }
        compose.waitForIdle()

        assertEquals(DevEinkPack.id, activePackId)
        val previewPixels = compose
            .onNodeWithTag("theme_editor_live_preview")
            .captureToImage()
            .toPixelMap()
        val chromaticCount = countChromaticPixels(previewPixels, minChroma = 0.08f)
        assertTrue(
            "48-slot ThemeEditorPreview under Locked DevEinkPack must render chromatic edited colors (got $chromaticCount chromatic pixels)",
            chromaticCount > 60,
        )
    }

    @Test
    fun t12_styleKitWireframeCardFallbackDoesNotDoubleTransformLockedPalette() {
        compose.setContent {
            ProvideMioStyleHost(
                themeSettings = ThemeSettings(colorMode = ColorMode.Light, themeId = ClaudePreset.id),
                effectSettings = EffectSettings(styleKitId = DevEinkPack.id),
                isDark = false,
            ) {
                StyleKitWireframeCard(
                    pack = MioOriginalPack,
                    selected = false,
                    onClick = {},
                )
            }
        }
        compose.waitForIdle()

        val cardPixels = compose
            .onNodeWithTag("style_preview_card_${MioOriginalPack.id}")
            .captureToImage()
            .toPixelMap()
        assertTrue(cardPixels.width > 0 && cardPixels.height > 0)
        val warmTerracottaPixels = countWarmChromaticPixels(cardPixels, minRedOverBlue = 0.08f)
        assertTrue(
            "StyleKitWireframeCard fallback (baseColorInput = null) for MioOriginalPack under active DevEinkPack " +
                "must preserve preset warm colors (R > B, e.g. Claude terracotta) rather than double-transforming " +
                "DevEinkPack's locked grayscale scheme (got $warmTerracottaPixels warm pixels)",
            warmTerracottaPixels > 40,
        )
    }

    @Test
    fun t12_customThemeListResolvesCardBackgroundFromSurfaceEngineInsteadOfHardcodedSurfaceBright() {
        val testPackId = "test_white_card_black_scheme"
        val whiteCardPack = MioOriginalPack.copy(
            id = testPackId,
            label = "Test White Card",
            description = "SurfaceSlot.Card is pure white while scheme.surfaceBright/surfaceContainer are black",
            resolveColors = { baseInput, tuning ->
                val base = MioOriginalPack.resolveColors(baseInput, tuning)
                val patchedScheme = base.colorScheme.copy(
                    surfaceBright = Color.Black,
                    surfaceContainer = Color.Black,
                    onSurface = Color.Black,
                )
                base.copy(
                    colorScheme = patchedScheme,
                    textColors = textColors(patchedScheme, base.extendColors),
                )
            },
            surfaceCompiler = { colors, isDark, tuning, allowGlass ->
                val base = MioOriginalPack.surfaceCompiler(colors, isDark, tuning, allowGlass)
                val whiteCardSpec = SurfaceSpec(fill = FillSpec.Solid(ColorSpec.Absolute(0xFFFFFFFFL)))
                fun patchSlots(pack: SurfaceSpecPack) = SurfaceSpecPack(
                    pack.slots + mapOf(
                        SurfaceSlot.Card to whiteCardSpec,
                        SurfaceSlot.CardSelected to whiteCardSpec,
                    ),
                )
                base.copy(
                    glassAllowedSlots = patchSlots(base.glassAllowedSlots),
                    opaqueFallbackSlots = patchSlots(base.opaqueFallbackSlots),
                    semantics = base.semantics.copy(
                        cardContainerColor = ColorSpec.Absolute(0xFFFFFFFFL),
                    ),
                )
            },
        )
        val allWhiteScheme = List(ColorSchemeArgbSize) { 0xFFFFFFFFL }
        val whiteTheme = CustomTheme(
            id = "custom_pure_white_t12",
            name = "纯白主题",
            lightSchemeArgb = allWhiteScheme,
            darkSchemeArgb = allWhiteScheme,
        )

        StylePackRegistry.register(whiteCardPack)
        try {
            compose.setContent {
                ProvideMioStyleHost(
                    themeSettings = ThemeSettings(colorMode = ColorMode.Light, themeId = ClaudePreset.id),
                    effectSettings = EffectSettings(styleKitId = testPackId),
                    isDark = false,
                ) {
                    Column {
                        CustomThemeList(
                            customThemes = listOf(whiteTheme),
                            selectedThemeId = "other_theme_id",
                            onThemeSelect = {},
                            onEditClick = {},
                            onDeleteRequest = {},
                            colorCatalog = AndroidColorCatalogFacade,
                        )
                    }
                }
            }
            compose.waitForIdle()

            val swatchDescription = RuntimeEnvironment.getApplication().getString(
                R.string.settings_apply_custom_theme,
                whiteTheme.name,
            )
            val swatchPixels = compose
                .onNodeWithContentDescription(swatchDescription)
                .captureToImage()
                .toPixelMap()
            assertTrue(swatchPixels.width > 0 && swatchPixels.height > 0)
            val darkOutlinePixels = countDarkPixels(swatchPixels, maxChannel = 0.85f)
            assertTrue(
                "Pure-white CustomThemeSwatch on a white SurfaceSlot.Card must draw a contrasting dark circular outline " +
                    "instead of miscomputing cardBackground from hardcoded scheme.surfaceBright/surfaceContainer (Black), " +
                    "which leaves the white swatch invisible (got $darkOutlinePixels dark outline pixels)",
                darkOutlinePixels > 40,
            )
        } finally {
            StylePackRegistry.unregister(testPackId)
        }
    }

    private fun countDarkPixels(pixels: PixelMap, maxChannel: Float): Int {
        var count = 0
        for (y in 0 until pixels.height) {
            for (x in 0 until pixels.width) {
                val c: Color = pixels[x, y]
                if (c.red < maxChannel && c.green < maxChannel && c.blue < maxChannel) count++
            }
        }
        return count
    }

    private fun countWarmChromaticPixels(pixels: PixelMap, minRedOverBlue: Float): Int {
        var count = 0
        for (y in 0 until pixels.height) {
            for (x in 0 until pixels.width) {
                val c: Color = pixels[x, y]
                if (c.red - c.blue >= minRedOverBlue) count++
            }
        }
        return count
    }

    private fun countChromaticPixels(pixels: PixelMap, minChroma: Float): Int {
        var count = 0
        for (y in 0 until pixels.height) {
            for (x in 0 until pixels.width) {
                val c: Color = pixels[x, y]
                val chroma = max(c.red, max(c.green, c.blue)) - min(c.red, min(c.green, c.blue))
                if (chroma >= minChroma) count++
            }
        }
        return count
    }
}

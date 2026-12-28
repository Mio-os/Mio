package com.mine.mio.feature.settings

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performSemanticsAction
import com.mine.mio.core.designsystem.theme.ProvideMioStyleHost
import com.mine.mio.core.designsystem.theme.style.LocalMioStyleKit
import com.mine.mio.core.designsystem.theme.style.StylePackRegistry
import com.mine.mio.core.designsystem.theme.style.packs.debug.DebugStylePackRegistry
import com.mine.mio.core.designsystem.theme.style.packs.debug.DevBrutalistPack
import com.mine.mio.core.designsystem.theme.style.packs.debug.DevEinkPack
import com.mine.mio.core.model.ColorMode
import com.mine.mio.core.model.EffectSettings
import com.mine.mio.core.model.StyleTuningValue
import com.mine.mio.core.model.ThemeSettings
import com.mine.mio.feature.settings.component.VisualStyleSection
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class PreferenceDebugTouchstoneToggleTest {

    @get:Rule
    val compose = createComposeRule()

    @Before
    fun resetBefore() = DebugStylePackRegistry.setEnabled(false)

    @After
    fun resetAfter() = DebugStylePackRegistry.setEnabled(false)

    @Test
    @Config(sdk = [36], qualifiers = "w412dp-h1200dp-xhdpi")
    fun debugScreenToggleDrivesRegistryVisualStyleCardsAndSilentHostFallback() {
        val debugViewModel = settingsLayoutViewModel()
        var showDebugPage by mutableStateOf(false)
        var selectedStyleKitId by mutableStateOf(StylePackRegistry.ID_FLOATING)
        var resolvedHostPackId: String? = null

        compose.setContent {
            ProvideMioStyleHost(
                themeSettings = ThemeSettings(colorMode = ColorMode.Light),
                effectSettings = EffectSettings(styleKitId = selectedStyleKitId),
                isDark = false,
            ) {
                resolvedHostPackId = LocalMioStyleKit.current.id
                if (showDebugPage) {
                    PreferenceDebugScreen(viewModel = debugViewModel, onBack = {})
                } else {
                    Column(modifier = Modifier.verticalScroll(rememberScrollState())) {
                        VisualStyleSection(
                            styleKitId = selectedStyleKitId,
                            onStyleKitSelect = { selectedStyleKitId = it },
                        )
                    }
                }
            }
        }
        compose.waitForIdle()

        // 1) Initially OFF: VisualStyleSection displays 4 built-in cards only
        assertFalse(DebugStylePackRegistry.enabled.value)
        assertEquals(4, StylePackRegistry.allVisible(includeDebug = false).size)
        for (builtIn in StylePackRegistry.builtIn) {
            compose.onNodeWithText(builtIn.label).assertExists()
        }
        compose.onNodeWithText(DevBrutalistPack.label).assertDoesNotExist()
        compose.onNodeWithText(DevEinkPack.label).assertDoesNotExist()

        // 2) Open PreferenceDebugScreen: touchstone toggle is visible and OFF -> toggle ON
        compose.runOnIdle { showDebugPage = true }
        compose.waitForIdle()

        compose.onNodeWithText("启用开发态极端试金石风格").performScrollTo().assertIsDisplayed()
        compose.onNodeWithTag("debug_touchstone_styles_switch").performScrollTo().assertIsOff()
        compose.onNodeWithTag("debug_touchstone_styles_switch").performClick()
        compose.waitForIdle()

        assertTrue(DebugStylePackRegistry.enabled.value)
        compose.onNodeWithTag("debug_touchstone_styles_switch").assertIsOn()

        // 3) Return to VisualStyleSection: now displays 4 + 2 = 6 style cards
        compose.runOnIdle { showDebugPage = false }
        compose.waitForIdle()

        assertEquals(6, StylePackRegistry.allVisible(includeDebug = true).size)
        for (builtIn in StylePackRegistry.builtIn) {
            compose.onNodeWithText(builtIn.label).assertExists()
        }
        compose.onNodeWithText(DevBrutalistPack.label).performScrollTo().assertIsDisplayed()
        compose.onNodeWithText(DevEinkPack.label).performScrollTo().assertIsDisplayed()

        // 4) Select DevBrutalistPack: host resolves dev_brutalist and declarative sliders render
        compose.onNodeWithText(DevBrutalistPack.label).performScrollTo().performClick()
        compose.waitForIdle()

        assertEquals(DevBrutalistPack.id, selectedStyleKitId)
        assertEquals(DevBrutalistPack.id, resolvedHostPackId)
        compose.onNodeWithTag("style_tuning_slider_border_width_dp").performScrollTo().assertIsDisplayed()
        compose.onNodeWithTag("style_tuning_slider_shadow_offset_dp").performScrollTo().assertIsDisplayed()

        // 5) Toggle OFF in PreferenceDebugScreen while dev_brutalist is active -> silent fallback to mio_floating
        compose.runOnIdle { showDebugPage = true }
        compose.waitForIdle()

        compose.onNodeWithTag("debug_touchstone_styles_switch").performScrollTo().performClick()
        compose.waitForIdle()

        assertFalse(DebugStylePackRegistry.enabled.value)
        assertEquals(
            "Disabling debug touchstones while dev_brutalist is selected must fall back host silently to mio_floating",
            StylePackRegistry.ID_FLOATING,
            resolvedHostPackId,
        )

        // 6) Return to VisualStyleSection: back to 4 built-in cards, touchstones removed
        compose.runOnIdle { showDebugPage = false }
        compose.waitForIdle()

        compose.onNodeWithText(DevBrutalistPack.label).assertDoesNotExist()
        compose.onNodeWithText(DevEinkPack.label).assertDoesNotExist()
        for (builtIn in StylePackRegistry.builtIn) {
            compose.onNodeWithText(builtIn.label).assertExists()
        }
    }

    @Test
    @Config(sdk = [36], qualifiers = "w412dp-h1200dp-xhdpi")
    fun fallbackAfterDisablingTouchstoneWritesTuningAndResetToOriginalBucket() {
        DebugStylePackRegistry.setEnabled(true)
        val liveEffect = MutableStateFlow(EffectSettings(styleKitId = DevBrutalistPack.id))
        val setCalls = mutableListOf<Triple<String, String, StyleTuningValue>>()
        val resetCalls = mutableListOf<String>()
        val repo = object : SettingsLayoutRepo(effect = liveEffect.value) {
            override val effectSettings: Flow<EffectSettings> get() = liveEffect
            override fun effectSettingsSnapshot(): EffectSettings = liveEffect.value

            override suspend fun setStyleTuningValue(styleKitId: String, key: String, value: StyleTuningValue) {
                setCalls += Triple(styleKitId, key, value)
                val updatedMap = liveEffect.value.tuningByStyleKit.toMutableMap()
                val bucket = updatedMap[styleKitId].orEmpty().toMutableMap()
                bucket[key] = value
                updatedMap[styleKitId] = bucket
                liveEffect.value = liveEffect.value.copy(tuningByStyleKit = updatedMap)
            }

            override suspend fun resetStyleTuning(styleKitId: String) {
                resetCalls += styleKitId
                val updatedMap = liveEffect.value.tuningByStyleKit.toMutableMap()
                updatedMap.remove(styleKitId)
                liveEffect.value = liveEffect.value.copy(tuningByStyleKit = updatedMap)
            }
        }
        val viewModel = SettingsViewModel(repo)

        // Disable debug packs while persisted styleKitId is still dev_brutalist -> silent fallback to mio_floating
        DebugStylePackRegistry.setEnabled(false)

        compose.setContent {
            ProvideMioStyleHost(
                themeSettings = ThemeSettings(colorMode = ColorMode.Light),
                effectSettings = liveEffect.value,
                isDark = false,
            ) {
                PreferenceVisualScreen(viewModel = viewModel, onBack = {})
            }
        }
        compose.waitForIdle()

        // Fallback active pack is mio_floating -> Original slider is rendered; Brutalist slider is gone
        compose.onNodeWithTag("style_tuning_slider_border_width_dp").assertDoesNotExist()
        compose.onNodeWithTag("style_tuning_slider_surface_opacity")
            .performScrollTo()
            .performSemanticsAction(SemanticsActions.SetProgress) { it(0.75f) }
        compose.waitForIdle()

        assertEquals(
            "Fallback tuning write must target resolved mio_floating bucket instead of dead dev_brutalist bucket",
            listOf(Triple(StylePackRegistry.ID_FLOATING, "surface_opacity", StyleTuningValue.FloatVal(0.75f))),
            setCalls,
        )

        compose.onNodeWithTag("style_tuning_reset").performScrollTo().performClick()
        compose.waitForIdle()

        assertEquals(
            "Fallback tuning reset must target resolved mio_floating bucket",
            listOf(StylePackRegistry.ID_FLOATING),
            resetCalls,
        )
    }
}

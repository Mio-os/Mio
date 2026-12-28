package com.mine.mio.feature.settings

import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performSemanticsAction
import com.mine.mio.core.designsystem.theme.MioTheme
import com.mine.mio.core.model.EffectSettings
import com.mine.mio.core.model.StyleTuningValue
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

// 外观偏好页 Compose 布局与结构守门（Robolectric）：
// 1. 保留 UI 风格（Mio 原风/纯新拟态/液态玻璃/Material 3 Expressive）、声明式风格微调、主题配色、背景与字体、动效；
// 2. T06 闭环守门：Mio 原风渲染 3 项微调，纯新拟态渲染 1 项斜面高光，M3E 空 schema 零渲染；
// 3. 反例守门：严禁回流重复「颜色模式」、旧材质大类切换（纯色/细颗粒/表面材质/材质微调）与「字体家族 / 导入字体」入口。
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class PreferenceVisualScreenLayoutTest {

    @get:Rule
    val compose = createComposeRule()

    @Test
    fun `外观偏好页展示风格配色背景动效且不含重复颜色模式与旧材质字体家族入口`() {
        compose.setContent {
            MioTheme {
                PreferenceVisualScreen(
                    viewModel = settingsLayoutViewModel(),
                    onBack = {},
                )
            }
        }
        compose.waitForIdle()

        compose.onNodeWithText("UI 风格").assertExists()
        compose.onNodeWithText("Mio 原风").assertExists()
        compose.onNodeWithText("纯新拟态").assertExists()
        compose.onNodeWithText("液态玻璃").assertExists()
        compose.onNodeWithText("Material 3 Expressive").assertExists()
        compose.onNodeWithText("主题配色").assertExists()
        compose.onNodeWithText("背景与字体").assertExists()
        compose.onNodeWithText("字体大小").assertExists()
        compose.onNodeWithText("字体粗细").assertExists()

        // T06: Mio 原风声明式微调 3 项自动渲染
        compose.onNodeWithText("风格参数微调").assertExists()
        compose.onNodeWithText("表面不透明度").assertExists()
        compose.onNodeWithText("模糊半径").assertExists()
        compose.onNodeWithText("描边强度").assertExists()

        // 1 包 1 字体收口：外观页严禁再展示字体家族与外部字体导入入口
        compose.onNodeWithText("字体家族").assertDoesNotExist()
        compose.onNodeWithText("自定义字体").assertDoesNotExist()
        compose.onNodeWithText("新建字体").assertDoesNotExist()

        // 反例守门：旧风格名称、重复颜色模式与旧材质大类切换不得回流
        compose.onNodeWithText("经典简洁").assertDoesNotExist()
        compose.onNodeWithText("沉浸悬浮").assertDoesNotExist()
        compose.onNodeWithText("iOS 液态玻璃").assertDoesNotExist()
        compose.onNodeWithText("颜色模式").assertDoesNotExist()
        compose.onNodeWithText("表面材质").assertDoesNotExist()
        compose.onNodeWithText("材质微调").assertDoesNotExist()
        compose.onNodeWithText("细颗粒").assertDoesNotExist()
        compose.onNodeWithText("玻璃").assertDoesNotExist()
    }

    @Test
    fun `t06_M3E空schema零渲染微调面板`() {
        compose.setContent {
            MioTheme {
                PreferenceVisualScreen(
                    viewModel = settingsLayoutViewModel(
                        effect = EffectSettings(styleKitId = EffectSettings.M3E_STYLE_KIT_ID),
                    ),
                    onBack = {},
                )
            }
        }
        compose.waitForIdle()

        compose.onNodeWithText("风格参数微调").assertDoesNotExist()
        compose.onNodeWithTag("style_tuning_panel").assertDoesNotExist()
        compose.onNodeWithText("表面不透明度").assertDoesNotExist()
        compose.onNodeWithText("斜面高光强度").assertDoesNotExist()
    }

    @Test
    fun `t06_纯新拟态展示单滑杆且拖动滑杆与点击恢复默认直连ViewModel写回仓库`() {
        val setCalls = mutableListOf<Triple<String, String, StyleTuningValue>>()
        val resetCalls = mutableListOf<String>()
        val repo = object : SettingsLayoutRepo(
            effect = EffectSettings(
                styleKitId = EffectSettings.NEUMORPHISM_STYLE_KIT_ID,
                tuningByStyleKit = mapOf(
                    EffectSettings.NEUMORPHISM_STYLE_KIT_ID to mapOf(
                        "bevel_strength" to StyleTuningValue.FloatVal(0.4f),
                    ),
                ),
            ),
        ) {
            override suspend fun setStyleTuningValue(styleKitId: String, key: String, value: StyleTuningValue) {
                setCalls += Triple(styleKitId, key, value)
            }

            override suspend fun resetStyleTuning(styleKitId: String) {
                resetCalls += styleKitId
            }
        }
        compose.setContent {
            MioTheme {
                PreferenceVisualScreen(
                    viewModel = SettingsViewModel(repo),
                    onBack = {},
                )
            }
        }
        compose.waitForIdle()

        compose.onNodeWithText("风格参数微调").performScrollTo().assertIsDisplayed()
        compose.onNodeWithText("斜面高光强度").performScrollTo().assertIsDisplayed()
        compose.onNodeWithText("模糊半径").assertDoesNotExist()

        compose.onNodeWithTag("style_tuning_slider_bevel_strength")
            .performScrollTo()
            .performSemanticsAction(SemanticsActions.SetProgress) { it(0.65f) }
        compose.waitForIdle()

        assertEquals(
            listOf(
                Triple(
                    EffectSettings.NEUMORPHISM_STYLE_KIT_ID,
                    "bevel_strength",
                    StyleTuningValue.FloatVal(0.65f),
                ),
            ),
            setCalls,
        )

        compose.onNodeWithTag("style_tuning_reset").performScrollTo().performClick()
        compose.waitForIdle()

        assertEquals(listOf(EffectSettings.NEUMORPHISM_STYLE_KIT_ID), resetCalls)
    }
}

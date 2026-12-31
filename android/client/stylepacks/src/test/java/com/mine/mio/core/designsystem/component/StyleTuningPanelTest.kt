package com.mine.mio.core.designsystem.component

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performSemanticsAction
import com.mine.mio.core.designsystem.theme.MioTheme
import com.mine.mio.core.designsystem.theme.style.StylePacksTestBootstrapRule
import com.mine.mio.core.designsystem.theme.style.StyleSettingSections
import com.mine.mio.core.designsystem.theme.style.StyleTuningParam
import com.mine.mio.core.designsystem.theme.style.StyleTuningSchema
import com.mine.mio.core.designsystem.theme.style.packs.original.MioOriginalPack
import com.mine.mio.core.model.StyleTuningValue
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class StyleTuningPanelTest {

    private val bootstrap = StylePacksTestBootstrapRule()
    private val compose = createComposeRule()

    @get:Rule
    val ruleChain: RuleChain = RuleChain.outerRule(bootstrap).around(compose)

    @Test
    fun emptySchemaRendersNothing() {
        compose.setContent {
            MioTheme(styleKit = MioOriginalPack) {
                StyleTuningPanel(
                    schema = StyleTuningSchema.Empty,
                    values = emptyMap(),
                    onValueChange = { _, _ -> },
                    onReset = {},
                )
            }
        }
        compose.waitForIdle()
        compose.onNodeWithText("风格参数微调").assertDoesNotExist()
        compose.onNodeWithTag("style_tuning_panel").assertDoesNotExist()
    }

    @Test
    fun declarativeSchemaRendersAllThreeParamTypesAndFiresCallbacks() {
        val schema = StyleTuningSchema(
            listOf(
                StyleTuningParam.FloatRange(
                    key = "blur",
                    label = "模糊强度",
                    min = 4f,
                    max = 32f,
                    step = 2f,
                    defaultValue = 16f,
                    unit = "dp",
                ),
                StyleTuningParam.BooleanToggle(
                    key = "scanlines",
                    label = "扫描线纹理",
                    defaultValue = false,
                ),
                StyleTuningParam.EnumChoice(
                    key = "density",
                    label = "密度档位",
                    options = linkedMapOf("compact" to "紧凑", "normal" to "标准", "roomy" to "舒展"),
                    defaultValue = "normal",
                ),
            ),
        )
        var values by mutableStateOf<Map<String, StyleTuningValue>>(emptyMap())
        val updates = mutableListOf<Pair<String, StyleTuningValue>>()
        var resetClicks = 0

        compose.setContent {
            MioTheme(styleKit = MioOriginalPack) {
                StyleTuningPanel(
                    schema = schema,
                    values = values,
                    onValueChange = { k, v ->
                        updates += k to v
                        values = values + (k to v)
                    },
                    onReset = {
                        resetClicks++
                        values = emptyMap()
                    },
                )
            }
        }
        compose.waitForIdle()

        compose.onNodeWithText("风格参数微调").assertIsDisplayed()
        compose.onNodeWithText("模糊强度").assertIsDisplayed()
        compose.onNodeWithText("16dp").assertIsDisplayed()
        compose.onNodeWithText("扫描线纹理").assertIsDisplayed()
        compose.onNodeWithText("密度档位").assertIsDisplayed()

        compose.onNodeWithTag("style_tuning_slider_blur")
            .performSemanticsAction(SemanticsActions.SetProgress) { it(24f) }
        compose.onNodeWithTag("style_tuning_toggle_scanlines").performClick()
        compose.onNodeWithTag("style_tuning_enum_density_compact").performClick()
        compose.waitForIdle()

        assertTrue(updates.contains("blur" to StyleTuningValue.FloatVal(24f)))
        assertTrue(updates.contains("scanlines" to StyleTuningValue.BoolVal(true)))
        assertTrue(updates.contains("density" to StyleTuningValue.TextVal("compact")))
        compose.onNodeWithText("24dp").assertIsDisplayed()

        compose.onNodeWithTag("style_tuning_reset").performClick()
        compose.waitForIdle()
        assertEquals(1, resetClicks)
    }

    @Test
    fun floatFormattingEliminatesBinaryTailDriftInRenderedPanel() {
        val schema = StyleTuningSchema(
            listOf(
                StyleTuningParam.FloatRange(key = "a", label = "参数A", min = 0f, max = 10f, step = 0.2f, defaultValue = 1.2f, unit = "dp"),
                StyleTuningParam.FloatRange(key = "b", label = "参数B", min = 0f, max = 100f, step = 0.05f, defaultValue = 99.95f, unit = "px"),
                StyleTuningParam.FloatRange(key = "c", label = "参数C", min = 0f, max = 32f, step = 1f, defaultValue = 16.0f, unit = "sp"),
                StyleTuningParam.FloatRange(key = "d", label = "参数D", min = 0f, max = 10f, step = 1f, defaultValue = 0f, unit = "ms"),
            ),
        )
        compose.setContent {
            MioTheme(styleKit = MioOriginalPack) {
                StyleTuningPanel(
                    schema = schema,
                    values = mapOf("d" to StyleTuningValue.FloatVal(-0.0f)),
                    onValueChange = { _, _ -> },
                    onReset = {},
                )
            }
        }
        compose.waitForIdle()
        compose.onNodeWithText("1.2dp").assertIsDisplayed()
        compose.onNodeWithText("99.95px").assertIsDisplayed()
        compose.onNodeWithText("16sp").assertIsDisplayed()
        compose.onNodeWithText("0ms").assertIsDisplayed()
    }

    @Test
    fun sectionHeadersGroupParametersWithHumanReadableLabels() {
        val schema = StyleTuningSchema(
            listOf(
                StyleTuningParam.FloatRange(
                    key = "opacity",
                    label = "透明度",
                    min = 0.5f,
                    max = 1f,
                    step = 0.1f,
                    defaultValue = 0.8f,
                    section = StyleSettingSections.SURFACE,
                ),
                StyleTuningParam.BooleanToggle(
                    key = "show_message_bubble",
                    label = "显示消息气泡",
                    defaultValue = true,
                    section = StyleSettingSections.CHAT,
                ),
                StyleTuningParam.BooleanToggle(
                    key = "scroll_bounce",
                    label = "列表滚动回弹",
                    defaultValue = false,
                    section = StyleSettingSections.MOTION,
                ),
            ),
        )
        compose.setContent {
            MioTheme(styleKit = MioOriginalPack) {
                StyleTuningPanel(
                    schema = schema,
                    values = emptyMap(),
                    onValueChange = { _, _ -> },
                    onReset = {},
                )
            }
        }
        compose.waitForIdle()
        compose.onNodeWithText("表面与材质").assertIsDisplayed()
        compose.onNodeWithText("聊天舞台").assertIsDisplayed()
        compose.onNodeWithText("动效与交互").assertIsDisplayed()
    }
}

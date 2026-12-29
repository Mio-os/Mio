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
import com.mine.mio.core.designsystem.theme.style.DesignSystemFakeBootstrapRule
import com.mine.mio.core.designsystem.theme.style.StyleTuningParam
import com.mine.mio.core.designsystem.theme.style.StyleTuningSchema
import com.mine.mio.core.model.StyleTuningValue
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.rules.RuleChain
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class StyleTuningPanelTest {

    private val bootstrap = DesignSystemFakeBootstrapRule()
    private val compose = createComposeRule()

    @get:Rule
    val ruleChain: RuleChain = RuleChain.outerRule(bootstrap).around(compose)

    @Test
    fun emptySchemaRendersNothing() {
        compose.setContent {
            MioTheme {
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
            MioTheme {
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
    fun formatCleanNumberEliminatesBinaryTailDrift() {
        assertEquals("1.2", formatCleanNumber(1.2f))
        assertEquals("99.95", formatCleanNumber(99.95f))
        assertEquals("16", formatCleanNumber(16.0f))
        assertEquals("0", formatCleanNumber(-0.0f))
    }
}

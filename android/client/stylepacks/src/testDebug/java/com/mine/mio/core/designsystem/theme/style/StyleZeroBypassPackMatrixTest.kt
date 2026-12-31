package com.mine.mio.core.designsystem.theme.style

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.rememberDatePickerState
import androidx.compose.material3.rememberTimePickerState
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import com.mine.mio.core.color.AndroidColorSource
import com.mine.mio.core.color.PresetThemes
import com.mine.mio.core.designsystem.component.MioLinearProgressIndicator
import com.mine.mio.core.designsystem.theme.BaseColorInput
import com.mine.mio.core.designsystem.theme.ProvideMioStyleHost
import com.mine.mio.core.designsystem.theme.style.packs.debug.DebugStylePackController
import com.mine.mio.core.designsystem.theme.style.packs.debug.DevBrutalistPack
import com.mine.mio.core.designsystem.theme.style.packs.debug.DevEinkPack
import com.mine.mio.core.designsystem.theme.style.packs.liquidglass.LiquidGlassPack
import com.mine.mio.core.designsystem.theme.style.packs.m3e.M3ePack
import com.mine.mio.core.designsystem.theme.style.packs.neumorphism.NeumorphismPack
import com.mine.mio.core.designsystem.theme.style.packs.original.MioOriginalPack
import com.mine.mio.core.model.ColorMode
import com.mine.mio.core.model.EffectSettings
import com.mine.mio.core.model.ThemeSettings
import java.time.LocalDate
import java.time.ZoneOffset
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * T-A5 + 6 套内置/试金石风格包零绕过能力引脚、8 槽形状归零矩阵与极端试金石进度条/日期/时间选择器实渲验证（Debug 专属测试源集）。
 */
@OptIn(ExperimentalMaterial3Api::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class StyleZeroBypassPackMatrixTest {

    private val bootstrap = StylePacksTestBootstrapRule()
    private val compose = createComposeRule()

    @get:Rule
    val rules: RuleChain = RuleChain.outerRule(bootstrap).around(compose)

    @Before
    fun resetBefore() = DebugStylePackController.setEnabled(false)

    @After
    fun resetAfter() = DebugStylePackController.setEnabled(false)

    private fun baseInput(isDark: Boolean): BaseColorInput =
        AndroidColorSource.resolveBaseColorInput(
            context = null,
            themeId = PresetThemes.first().id,
            customThemes = emptyList(),
            dynamicColor = false,
            isDark = isDark,
        )

    @Test
    fun tA5_surfaceEngineAllowsBlurMatchesAllSixPacksAndAllowGlassFlag() {
        for (isDark in listOf(false, true)) {
            val input = baseInput(isDark)

            // 零模糊家族：无论 allowGlass=true/false 均必须为 false
            for (noBlurPack in listOf(DevEinkPack, DevBrutalistPack, NeumorphismPack, M3ePack)) {
                val engineGlassOn = SurfaceEngine(StyleResolver.resolve(noBlurPack, emptyMap(), input, allowGlass = true))
                val engineGlassOff = SurfaceEngine(StyleResolver.resolve(noBlurPack, emptyMap(), input, allowGlass = false))
                assertFalse("${noBlurPack.id} (dark=$isDark) allowsBlur must be false", engineGlassOn.allowsBlur)
                assertFalse("${noBlurPack.id} (dark=$isDark, glassOff) allowsBlur must be false", engineGlassOff.allowsBlur)
            }

            // 支持模糊家族：allowGlass=true 时为 true，allowGlass=false 时降级 false
            for (blurPack in listOf(LiquidGlassPack, MioOriginalPack)) {
                val engineGlassOn = SurfaceEngine(StyleResolver.resolve(blurPack, emptyMap(), input, allowGlass = true))
                val engineGlassOff = SurfaceEngine(StyleResolver.resolve(blurPack, emptyMap(), input, allowGlass = false))
                assertTrue("${blurPack.id} (dark=$isDark) allowsBlur must be true when allowGlass=true", engineGlassOn.allowsBlur)
                assertFalse("${blurPack.id} (dark=$isDark) allowsBlur must be false when allowGlass=false", engineGlassOff.allowsBlur)
            }
        }
    }

    @Test
    fun sharpTouchstonePacksZeroAllEightMaterialShapeSlots() {
        val probeSize = Size(200f, 200f)
        val probeDensity = Density(1f)
        for (pack in listOf(DevBrutalistPack, DevEinkPack)) {
            val m3 = pack.tokens.shapes.toMaterialShapes()
            for (shape in listOf(
                m3.extraSmall,
                m3.small,
                m3.medium,
                m3.large,
                m3.largeIncreased,
                m3.extraLarge,
                m3.extraLargeIncreased,
                m3.extraExtraLarge,
            )) {
                assertEquals("${pack.id} corner must be 0", 0f, shape.topStart.toPx(probeSize, probeDensity), 1e-4f)
                assertEquals("${pack.id} corner must be 0", 0f, shape.bottomEnd.toPx(probeSize, probeDensity), 1e-4f)
            }
        }
    }

    @Test
    @Config(sdk = [36], qualifiers = "w412dp-h1200dp-xhdpi")
    fun devBrutalistRendersSharpLinearProgressDateStepperAndTimeInput() {
        assertTouchstoneProgressAndPickersRender(DevBrutalistPack.id)
    }

    @Test
    @Config(sdk = [36], qualifiers = "w412dp-h1200dp-xhdpi")
    fun devEinkRendersSharpLinearProgressDateStepperAndTimeInput() {
        assertTouchstoneProgressAndPickersRender(DevEinkPack.id)
    }

    private fun assertTouchstoneProgressAndPickersRender(packId: String) {
        DebugStylePackController.setEnabled(true)
        val initialDateMillis = LocalDate.of(2026, 4, 15)
            .atStartOfDay(ZoneOffset.UTC)
            .toInstant()
            .toEpochMilli()
        val expectedNextDayMillis = LocalDate.of(2026, 4, 16)
            .atStartOfDay(ZoneOffset.UTC)
            .toInstant()
            .toEpochMilli()
        var latestSelectedDateMillis: Long? = null

        compose.setContent {
            ProvideMioStyleHost(
                themeSettings = ThemeSettings(colorMode = ColorMode.Light),
                effectSettings = EffectSettings(styleKitId = packId),
                isDark = false,
            ) {
                val renderer = LocalMioStyleKit.current.controlRenderer
                val dateState = rememberDatePickerState(initialSelectedDateMillis = initialDateMillis)
                val timeState = rememberTimePickerState(initialHour = 14, initialMinute = 30, is24Hour = true)
                latestSelectedDateMillis = dateState.selectedDateMillis

                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    MioLinearProgressIndicator(
                        progress = { 0.5f },
                        modifier = Modifier.testTag("linear_determinate"),
                    )
                    MioLinearProgressIndicator(
                        modifier = Modifier.testTag("linear_indeterminate"),
                    )
                    renderer.DatePicker(
                        state = dateState,
                        modifier = Modifier.testTag("sharp_date_picker"),
                    )
                    renderer.TimePicker(
                        state = timeState,
                        modifier = Modifier.testTag("sharp_time_picker"),
                    )
                }
            }
        }
        compose.waitForIdle()

        // 1) 线性进度条（定值 + 不定值）均真实挂载且上报进度语义
        val linearNode = compose.onNodeWithTag("linear_determinate").fetchSemanticsNode()
        assertEquals(ProgressBarRangeInfo(0.5f, 0f..1f), linearNode.config[SemanticsProperties.ProgressBarRangeInfo])
        compose.onNodeWithTag("linear_indeterminate").assertExists()

        // 2) 日期选择器：纯直角数字步进面板正确显示初始日期并直接驱动 DatePickerState.selectedDateMillis
        compose.onNodeWithTag("sharp_date_picker").assertExists()
        compose.onNodeWithText("2026-04-15").assertExists()
        compose.onNodeWithContentDescription("增加日期").performClick()
        compose.waitForIdle()
        compose.onNodeWithText("2026-04-16").assertExists()
        assertEquals(expectedNextDayMillis, latestSelectedDateMillis)

        // 3) 时间选择器：采用 M3 TimeInput 矩形数字输入（零圆形时钟盘），小时与分钟字段均存在可编辑输入框
        compose.onNodeWithTag("sharp_time_picker").assertExists()
        assertTrue(
            "TimeInput must render editable hour text field with '14'",
            compose.onAllNodesWithText("14").fetchSemanticsNodes()
                .any { it.config.getOrNull(SemanticsProperties.IsEditable) == true },
        )
        assertTrue(
            "TimeInput must render editable minute text field with '30'",
            compose.onAllNodesWithText("30").fetchSemanticsNodes()
                .any { it.config.getOrNull(SemanticsProperties.IsEditable) == true },
        )
    }
}

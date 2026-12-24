package com.mine.mio.core.designsystem.component

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.click
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.unit.dp
import com.mine.mio.core.designsystem.theme.MioTheme
import com.mine.mio.core.designsystem.theme.style.CanvasThemeMode
import com.mine.mio.core.designsystem.theme.style.ControlSkin
import com.mine.mio.core.designsystem.theme.style.LocalSurfaceEngine
import com.mine.mio.core.designsystem.theme.style.MioControlTheme
import com.mine.mio.core.designsystem.theme.style.MioStyleKit
import com.mine.mio.core.designsystem.theme.style.MioStyleKits
import com.mine.mio.core.designsystem.theme.style.SurfaceSlot
import com.mine.mio.core.designsystem.theme.style.rememberMonolithColors
import com.mine.mio.core.designsystem.theme.style.rememberSurfaceEngine
import com.mine.mio.core.designsystem.theme.style.surface
import com.mine.mio.core.model.ModelInfo
import com.mine.mio.core.model.SurfacePackRecipes
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class CardGroupVariantTest {

    @get:Rule
    val compose = createComposeRule()

    private fun verifyGroupRendersAndClicks(kit: MioStyleKit) {
        var clicked = false
        compose.setContent {
            val pack = SurfacePackRecipes.defaultForStyleKit(kit.id)
            MioTheme(styleKit = kit) {
                val engine = rememberSurfaceEngine(activePack = pack, styleKit = kit)
                CompositionLocalProvider(LocalSurfaceEngine provides engine) {
                    var expanded by remember { mutableStateOf(false) }
                    CardGroup(title = { Text("设置分组") }) {
                        header { Text("子分区") }
                        item(
                            onClick = { clicked = true },
                            headlineContent = { Text("主条目") },
                            supportingContent = { Text("副说明") },
                        )
                        expandableItem(
                            expanded = expanded,
                            onExpandedChange = { expanded = it },
                            headlineContent = { Text("展开项") },
                        ) {
                            Text("已展开内容")
                        }
                    }
                }
            }
        }
        compose.onNodeWithText("设置分组").assertIsDisplayed()
        compose.onNodeWithText("子分区").assertIsDisplayed()
        compose.onNodeWithText("主条目").performClick()
        assertTrue("点击主条目未触发回调 (${kit.id})", clicked)
        compose.onNodeWithText("展开项").performClick()
        compose.onNodeWithText("已展开内容").assertIsDisplayed()
    }

    @Test
    fun splitVariantRendersHeaderItemAndExpandable() {
        verifyGroupRendersAndClicks(MioStyleKits.Classic)
    }

    @Test
    fun singleEtchedNeumorphismVariantRendersUnifiedShellAndClicks() {
        verifyGroupRendersAndClicks(MioStyleKits.Neumorphism)
    }

    @Test
    fun singleHairlineInsetLiquidGlassVariantRendersUnifiedShellAndClicks() {
        verifyGroupRendersAndClicks(MioStyleKits.LiquidGlass)
    }

    @Test
    fun orthogonalLiquidGlassKitWithMonolithPackRendersCleanly() {
        var clicked = false
        compose.setContent {
            MioTheme(styleKit = MioStyleKits.LiquidGlass, darkTheme = false) {
                val engine = rememberSurfaceEngine(SurfacePackRecipes.Neumorphism, MioStyleKits.LiquidGlass)
                CompositionLocalProvider(LocalSurfaceEngine provides engine) {
                    CardGroup(title = { Text("正交混搭分组") }) {
                        item(onClick = { clicked = true }, headlineContent = { Text("条目一") })
                        item(headlineContent = { Text("条目二") })
                    }
                }
            }
        }
        compose.onNodeWithText("正交混搭分组").assertIsDisplayed()
        compose.onNodeWithText("条目一").performClick()
        assertTrue(clicked)
    }

    @Test
    fun directionalBevelZeroSizeDoesNotThrowAndPageCanvasMatchesOpticalBase() {
        var neuCanvas: Color? = null
        var neuBase: Color? = null
        var lgDarkCanvas: Color? = null
        compose.setContent {
            MioTheme(styleKit = MioStyleKits.Neumorphism, darkTheme = false) {
                val neuEngine = rememberSurfaceEngine(SurfacePackRecipes.Neumorphism, MioStyleKits.Neumorphism)
                CompositionLocalProvider(LocalSurfaceEngine provides neuEngine) {
                    neuCanvas = neuEngine.pageCanvasColor(Color.Magenta)
                    neuBase = rememberMonolithColors().base
                    // 0dp 退化尺寸下 135° 斜面描边安全跳过，绝不抛出 LinearGradient(0,0,0,0) 异常
                    Box(
                        modifier = Modifier
                            .size(0.dp)
                            .surface(neuEngine.surface(SurfaceSlot.FoldedBox, null), RoundedCornerShape(12.dp)),
                    )
                }
            }
            MioTheme(styleKit = MioStyleKits.LiquidGlass, darkTheme = true) {
                val lgEngine = rememberSurfaceEngine(SurfacePackRecipes.LiquidGlass, MioStyleKits.LiquidGlass)
                lgDarkCanvas = lgEngine.pageCanvasColor(Color.Magenta)
            }
        }
        compose.waitForIdle()
        assertEquals(neuBase, neuCanvas)
        assertEquals(Color.Black, lgDarkCanvas)
    }

    @Test
    fun syntheticCustomCpuStyleKitPlugsIntoAllGlobalControlsWithoutIdBranches() {
        // 构造未在 MioStyleKits.builtIn 注册的合成第 5 套自定义 CPU 风格包，验证全套主板控件零特判即插即用
        val syntheticCpuKit = MioStyleKits.Neumorphism.copy(
            id = "custom_braun_cpu_v5",
            label = "合成第5套CPU",
            canvasThemeMode = CanvasThemeMode.MonolithBase,
            controlTheme = MioControlTheme(
                skin = ControlSkin.TactileMonolith,
                accentIndicatorDot = true,
                pressFlipsToInset = true,
                flattenGroupedCards = true,
                fieldUsesInsetWell = true,
            ),
        )
        var switchOn by mutableStateOf(false)
        var selectedMode by mutableStateOf("自动")
        var chipSelected by mutableStateOf(false)
        var buttonClicks = 0
        var entityClicks = 0
        compose.setContent {
            MioTheme(styleKit = syntheticCpuKit, darkTheme = false) {
                val engine = rememberSurfaceEngine(SurfacePackRecipes.Neumorphism, syntheticCpuKit)
                CompositionLocalProvider(LocalSurfaceEngine provides engine) {
                    var text by remember { mutableStateOf("") }
                    var sliderVal by remember { mutableFloatStateOf(0.5f) }
                    Column {
                        SegmentedChoiceRow(
                            options = listOf("自动", "浅色", "深色"),
                            selected = selectedMode,
                            onSelect = { selectedMode = it },
                            label = { it },
                        )
                        PlainToggleRow(
                            label = "全局开关",
                            checked = switchOn,
                            onCheckedChange = { switchOn = it },
                        )
                        EntityCard(
                            title = "预设提示词气泡",
                            subtitle = "注入位置",
                            badge = "默认",
                            onClick = { entityClicks += 1 },
                        )
                        ModelCard(
                            model = ModelInfo(id = "m1", wireId = "gpt-4o", name = "GPT-4o", providerId = "p1", providerName = "OpenAI"),
                            selected = true,
                            onClick = {},
                        )
                        WideCapsule(text = "角色预设", noneText = "未绑定")
                        ValuePill(text = "跟随系统")
                        MioButton(onClick = { buttonClicks += 1 }) { Text("主按钮") }
                        MioChip(
                            selected = chipSelected,
                            onClick = { chipSelected = !chipSelected },
                            label = { Text("筛选芯片") },
                        )
                        MioSlider(value = sliderVal, onValueChange = { sliderVal = it })
                        EditorTextField(label = "名称", value = text, onValueChange = { text = it })
                    }
                }
            }
        }
        compose.onNodeWithText("深色").performClick()
        assertEquals("深色", selectedMode)
        compose.onNodeWithText("预设提示词气泡").performClick()
        assertEquals(1, entityClicks)
        compose.onNodeWithText("主按钮").performClick()
        assertEquals(1, buttonClicks)
        compose.onNodeWithText("筛选芯片").performClick()
        assertTrue(chipSelected)
    }

    @Test
    fun `TactileMonolith 下全宽 MioButton 与 MioChip 左右边缘热区完整无死区`() {
        var buttonClicks = 0
        var chipClicks = 0
        compose.setContent {
            MioTheme(styleKit = MioStyleKits.Neumorphism) {
                Column(Modifier.width(320.dp)) {
                    MioButton(
                        onClick = { buttonClicks += 1 },
                        modifier = Modifier.fillMaxWidth().testTag("full_btn"),
                    ) {
                        Text("确定")
                    }
                    MioChip(
                        selected = false,
                        onClick = { chipClicks += 1 },
                        label = { Text("标签") },
                        modifier = Modifier.fillMaxWidth().testTag("full_chip"),
                    )
                }
            }
        }
        compose.onNodeWithTag("full_btn").performTouchInput { click(Offset(12f, centerY)) }
        compose.onNodeWithTag("full_btn").performTouchInput { click(Offset(width - 12f, centerY)) }
        assertEquals("全宽新拟态按钮左右边缘点击均须生效", 2, buttonClicks)

        compose.onNodeWithTag("full_chip").performTouchInput { click(Offset(12f, centerY)) }
        compose.onNodeWithTag("full_chip").performTouchInput { click(Offset(width - 12f, centerY)) }
        assertEquals("全宽新拟态芯片左右边缘点击均须生效", 2, chipClicks)
    }

    @Test
    fun `MioSwitch 触控热区不小于44dp 且 SegmentedChoiceRow 与 AppDialogSurface 完整透传最小尺寸约束`() {
        var monoChecked by mutableStateOf(false)
        var glassChecked by mutableStateOf(false)
        var selectedSeg by mutableStateOf("A")
        compose.setContent {
            Column(Modifier.width(320.dp)) {
                MioTheme(styleKit = MioStyleKits.Neumorphism) {
                    MioSwitch(
                        checked = monoChecked,
                        onCheckedChange = { monoChecked = it },
                        modifier = Modifier.testTag("mono_switch"),
                    )
                    SegmentedChoiceRow(
                        options = listOf("A", "B"),
                        selected = selectedSeg,
                        onSelect = { selectedSeg = it },
                        label = { it },
                        modifier = Modifier.testTag("mono_seg"),
                    )
                    AppDialogSurface(modifier = Modifier.width(260.dp)) {
                        Box(Modifier.testTag("dialog_inner")) {
                            Text("短")
                        }
                    }
                }
                MioTheme(styleKit = MioStyleKits.LiquidGlass) {
                    MioSwitch(
                        checked = glassChecked,
                        onCheckedChange = { glassChecked = it },
                        modifier = Modifier.testTag("glass_switch"),
                    )
                }
            }
        }
        val monoBounds = compose.onNodeWithTag("mono_switch").fetchSemanticsNode().boundsInRoot
        val glassBounds = compose.onNodeWithTag("glass_switch").fetchSemanticsNode().boundsInRoot
        val minTouchPx = with(compose.density) { 44.dp.toPx() }
        assertTrue("TactileMonolith MioSwitch 高度须 >= 44dp", monoBounds.height >= minTouchPx - 1f)
        assertTrue("LiquidCrystal MioSwitch 高度须 >= 44dp", glassBounds.height >= minTouchPx - 1f)

        compose.onNodeWithTag("mono_switch").performClick()
        compose.onNodeWithTag("glass_switch").performClick()
        assertTrue(monoChecked)
        assertTrue(glassChecked)

        // 点击 SegmentedChoiceRow 选项 B 的顶部边缘（距上沿 2px）必须触发选中，且热区高度 >= 44dp
        val segBounds = compose.onNodeWithText("B").fetchSemanticsNode().boundsInRoot
        assertTrue("SegmentedChoiceRow 选项高度须 >= 44dp (实测 ${segBounds.height})", segBounds.height >= minTouchPx - 1f)
        compose.onNodeWithText("B").performTouchInput { click(Offset(centerX, 2f)) }
        assertEquals("B", selectedSeg)

        // AppDialogSurface(width = 260.dp) 必须将 minWidth 透传至子容器
        val dialogInnerWidthPx = compose.onNodeWithTag("dialog_inner").fetchSemanticsNode().size.width
        val expected260Px = with(compose.density) { 260.dp.toPx() }
        assertEquals(expected260Px, dialogInnerWidthPx.toFloat(), 2f)
    }

    @Test
    fun `MioChip 与 MioButton 在 TactileMonolith 与 LiquidCrystal 下触控热区不小于44dp 且兼容全宽`() {
        var monoChipClicks = 0
        var glassChipClicks = 0
        var monoBtnClicks = 0
        compose.setContent {
            Column(Modifier.width(320.dp)) {
                MioTheme(styleKit = MioStyleKits.Neumorphism) {
                    MioChip(
                        selected = false,
                        onClick = { monoChipClicks += 1 },
                        label = { Text("短") },
                        modifier = Modifier.testTag("mono_chip"),
                    )
                    MioChip(
                        selected = true,
                        onClick = { monoChipClicks += 1 },
                        label = { Text("全宽芯片") },
                        modifier = Modifier.fillMaxWidth().testTag("mono_full_chip"),
                    )
                    MioButton(
                        onClick = { monoBtnClicks += 1 },
                        modifier = Modifier.testTag("mono_btn"),
                    ) {
                        Text("钮")
                    }
                }
                MioTheme(styleKit = MioStyleKits.LiquidGlass) {
                    MioChip(
                        selected = false,
                        onClick = { glassChipClicks += 1 },
                        label = { Text("短") },
                        modifier = Modifier.testTag("glass_chip"),
                    )
                    MioChip(
                        selected = true,
                        onClick = { glassChipClicks += 1 },
                        label = { Text("液态全宽") },
                        modifier = Modifier.fillMaxWidth().testTag("glass_full_chip"),
                    )
                }
            }
        }
        val minTouchPx = with(compose.density) { 44.dp.toPx() }
        val expectedFullPx = with(compose.density) { 320.dp.toPx() }
        for (tag in listOf("mono_chip", "mono_full_chip", "mono_btn", "glass_chip", "glass_full_chip")) {
            val bounds = compose.onNodeWithTag(tag).fetchSemanticsNode().boundsInRoot
            assertTrue("$tag 触控高度须 >= 44dp (实测 ${bounds.height})", bounds.height >= minTouchPx - 1f)
            assertTrue("$tag 触控宽度须 >= 44dp (实测 ${bounds.width})", bounds.width >= minTouchPx - 1f)
        }
        assertEquals(expectedFullPx, compose.onNodeWithTag("mono_full_chip").fetchSemanticsNode().size.width.toFloat(), 2f)
        assertEquals(expectedFullPx, compose.onNodeWithTag("glass_full_chip").fetchSemanticsNode().size.width.toFloat(), 2f)

        // 点击顶部边缘 2px 与右侧边缘均须命中
        compose.onNodeWithTag("mono_chip").performTouchInput { click(Offset(centerX, 2f)) }
        compose.onNodeWithTag("mono_full_chip").performTouchInput { click(Offset(width - 12f, 2f)) }
        compose.onNodeWithTag("mono_btn").performTouchInput { click(Offset(centerX, 2f)) }
        compose.onNodeWithTag("glass_chip").performTouchInput { click(Offset(centerX, 2f)) }
        compose.onNodeWithTag("glass_full_chip").performTouchInput { click(Offset(width - 12f, 2f)) }
        assertEquals(2, monoChipClicks)
        assertEquals(1, monoBtnClicks)
        assertEquals(2, glassChipClicks)
    }
}

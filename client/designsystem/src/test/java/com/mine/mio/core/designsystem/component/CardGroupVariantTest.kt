package com.mine.mio.core.designsystem.component

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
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
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
@GraphicsMode(GraphicsMode.Mode.NATIVE)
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
        verifyGroupRendersAndClicks(MioStyleKits.Original)
    }

    @Test
    fun splitVariantItemsRenderViaSurfaceSlotCardUnderTonalPack() {
        var cardSlotColor = Color.Unspecified
        var surfaceBright = Color.Unspecified
        compose.setContent {
            MioTheme(styleKit = MioStyleKits.Original, darkTheme = true) {
                val scheme = MaterialTheme.colorScheme
                cardSlotColor = scheme.surfaceContainerLowest
                surfaceBright = scheme.surfaceBright
                val engine = rememberSurfaceEngine(SurfacePackRecipes.Tonal, MioStyleKits.Original)
                CompositionLocalProvider(LocalSurfaceEngine provides engine) {
                    CardGroup {
                        item(
                            modifier = Modifier.testTag("split_row"),
                            headlineContent = { Text("") },
                        )
                        expandableItem(
                            expanded = false,
                            onExpandedChange = {},
                            modifier = Modifier.testTag("split_expandable"),
                            headlineContent = { Text("") },
                        ) {}
                    }
                }
            }
        }
        compose.waitForIdle()
        assertNotEquals("Test theme must distinguish Card slot from surfaceBright", surfaceBright, cardSlotColor)
        listOf("split_row", "split_expandable").forEach { tag ->
            val pixels = compose.onNodeWithTag(tag).captureToImage().toPixelMap()
            val sample = pixels[pixels.width / 2, pixels.height / 2]
            assertEquals("Split $tag must sample SurfaceSlot.Card color", cardSlotColor.red, sample.red, 0.02f)
            assertEquals("Split $tag must sample SurfaceSlot.Card color", cardSlotColor.green, sample.green, 0.02f)
            assertEquals("Split $tag must sample SurfaceSlot.Card color", cardSlotColor.blue, sample.blue, 0.02f)
        }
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
}

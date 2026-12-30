package com.mine.mio.core.designsystem.component

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Outline
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import com.mine.mio.core.designsystem.theme.ColorPolicy
import com.mine.mio.core.designsystem.theme.MioTheme
import com.mine.mio.core.designsystem.theme.styleColors
import com.mine.mio.core.designsystem.theme.style.ChromeBlurTarget
import com.mine.mio.core.designsystem.theme.style.ColorSpec
import com.mine.mio.core.designsystem.theme.style.CompiledSurfacePack
import com.mine.mio.core.designsystem.theme.style.CornerCurve
import com.mine.mio.core.designsystem.theme.style.FillSpec
import com.mine.mio.core.designsystem.theme.style.LocalSurfaceEngine
import com.mine.mio.core.designsystem.theme.style.PreferenceSuspensions
import com.mine.mio.core.designsystem.theme.style.StylePack
import com.mine.mio.core.designsystem.theme.style.StylePackTokens
import com.mine.mio.core.designsystem.theme.style.StylePacksTestBootstrapRule
import com.mine.mio.core.designsystem.theme.style.StyleShapeTokens
import com.mine.mio.core.designsystem.theme.style.StyleTuningSchema
import com.mine.mio.core.designsystem.theme.style.SurfaceSlot
import com.mine.mio.core.designsystem.theme.style.SurfaceSpec
import com.mine.mio.core.designsystem.theme.style.SurfaceSpecPack
import com.mine.mio.core.designsystem.theme.style.packs.liquidglass.LiquidGlassPack
import com.mine.mio.core.designsystem.theme.style.packs.m3e.M3ePack
import com.mine.mio.core.designsystem.theme.style.packs.neumorphism.NeumorphismControlRenderer
import com.mine.mio.core.designsystem.theme.style.packs.neumorphism.NeumorphismPack
import com.mine.mio.core.designsystem.theme.style.packs.neumorphism.deriveMonolithColors
import com.mine.mio.core.designsystem.theme.style.packs.original.MioOriginalPack
import com.mine.mio.core.designsystem.theme.style.passthroughTestResolveColors
import com.mine.mio.core.designsystem.theme.style.surface
import com.mine.mio.core.designsystem.theme.style.testCompiledSemantics
import com.mine.mio.core.model.ModelInfo
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class CardGroupVariantTest {

    private val bootstrap = StylePacksTestBootstrapRule()
    private val compose = createComposeRule()

    @get:Rule
    val rules: RuleChain = RuleChain.outerRule(bootstrap).around(compose)

    private fun verifyGroupRendersAndClicks(pack: StylePack) {
        var clicked = false
        compose.setContent {
            MioTheme(styleKit = pack) {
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
        compose.onNodeWithText("设置分组").assertIsDisplayed()
        compose.onNodeWithText("子分区").assertIsDisplayed()
        compose.onNodeWithText("主条目").performClick()
        assertTrue("点击主条目未触发回调 (${pack.id})", clicked)
        compose.onNodeWithText("展开项").performClick()
        compose.onNodeWithText("已展开内容").assertIsDisplayed()
    }

    @Test
    fun splitVariantRendersHeaderItemAndExpandable() {
        verifyGroupRendersAndClicks(MioOriginalPack)
    }

    private fun verifySplitVariantCardColor(darkTheme: Boolean) {
        var cardSlotColor = Color.Unspecified
        var compareSlotColor = Color.Unspecified
        compose.setContent {
            MioTheme(styleKit = M3ePack, darkTheme = darkTheme) {
                val scheme = MaterialTheme.styleColors.colorScheme
                cardSlotColor = if (darkTheme) scheme.surfaceContainer else scheme.surfaceContainerLowest
                compareSlotColor = if (darkTheme) scheme.surfaceBright else scheme.surfaceContainerLow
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
        compose.waitForIdle()
        assertNotEquals("Test theme must distinguish Card slot from compare slot", compareSlotColor, cardSlotColor)
        listOf("split_row", "split_expandable").forEach { tag ->
            val pixels = compose.onNodeWithTag(tag).captureToImage().toPixelMap()
            val sample = pixels[pixels.width / 2, pixels.height / 2]
            assertEquals("Split $tag (dark=$darkTheme) must sample SurfaceSlot.Card color", cardSlotColor.red, sample.red, 0.02f)
            assertEquals("Split $tag (dark=$darkTheme) must sample SurfaceSlot.Card color", cardSlotColor.green, sample.green, 0.02f)
            assertEquals("Split $tag (dark=$darkTheme) must sample SurfaceSlot.Card color", cardSlotColor.blue, sample.blue, 0.02f)
        }
    }

    @Test
    fun splitVariantItemsRenderViaSurfaceSlotCardUnderM3ePack() {
        verifySplitVariantCardColor(darkTheme = true)
    }

    @Test
    fun splitVariantItemsRenderViaSurfaceSlotCardUnderM3ePackLight() {
        verifySplitVariantCardColor(darkTheme = false)
    }

    @Test
    fun singleEtchedNeumorphismVariantRendersUnifiedShellAndClicks() {
        verifyGroupRendersAndClicks(NeumorphismPack)
    }

    @Test
    fun singleHairlineInsetLiquidGlassVariantRendersUnifiedShellAndClicks() {
        verifyGroupRendersAndClicks(LiquidGlassPack)
    }

    @Test
    fun customMixedPackCombinesLiquidGlassGeometryWithMonolithSurfaceCleanly() {
        var clicked = false
        val mixedPack = LiquidGlassPack.copy(
            id = "test_mixed_lg_monolith",
            resolveColors = NeumorphismPack.resolveColors,
            surfaceCompiler = NeumorphismPack.surfaceCompiler,
        )
        compose.setContent {
            MioTheme(styleKit = mixedPack, darkTheme = false) {
                CardGroup(title = { Text("正交混搭分组") }) {
                    item(onClick = { clicked = true }, headlineContent = { Text("条目一") })
                    item(headlineContent = { Text("条目二") })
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
            MioTheme(styleKit = NeumorphismPack, darkTheme = false) {
                val scheme = MaterialTheme.colorScheme
                val neuEngine = LocalSurfaceEngine.current
                neuCanvas = neuEngine.pageCanvasColor()
                neuBase = deriveMonolithColors(scheme.surfaceContainerHigh, scheme.surfaceContainer, isDark = false).base
                Box(
                    modifier = Modifier
                        .size(0.dp)
                        .surface(neuEngine.surface(SurfaceSlot.FoldedBox, null), RoundedCornerShape(12.dp)),
                )
            }
            MioTheme(styleKit = LiquidGlassPack, darkTheme = true) {
                val lgEngine = LocalSurfaceEngine.current
                lgDarkCanvas = lgEngine.pageCanvasColor()
            }
        }
        compose.waitForIdle()
        assertEquals(neuBase, neuCanvas)
        assertEquals(Color.Black, lgDarkCanvas)
    }

    @Test
    fun syntheticCustomCpuStyleKitPlugsIntoAllGlobalControlsWithoutIdBranches() {
        val syntheticPack = NeumorphismPack.copy(
            id = "custom_braun_cpu_v5",
            label = "合成第5套CPU",
            controlRenderer = NeumorphismControlRenderer,
        )
        var switchOn by mutableStateOf(false)
        var selectedMode by mutableStateOf("自动")
        var chipSelected by mutableStateOf(false)
        var buttonClicks = 0
        var entityClicks = 0
        compose.setContent {
            MioTheme(styleKit = syntheticPack, darkTheme = false) {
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
    fun t12_unifiedShellCardGroupHotSwitchesBetweenRoundedAndSharpGeometryWithSameCornerCurve() {
        var latestCardShape: Shape? = null

        fun buildHotSwitchPack(id: String, shapes: StyleShapeTokens): StylePack = StylePack(
            id = id,
            label = id,
            description = "UnifiedShellCardGroup hot switch regression pack",
            colorPolicy = ColorPolicy.Full,
            tuningSchema = StyleTuningSchema.Empty,
            suspensions = PreferenceSuspensions.None,
            chromeBlurTarget = ChromeBlurTarget.None,
            controlRenderer = NeumorphismControlRenderer,
            tokens = com.mine.mio.core.designsystem.theme.style.packs.original.MioOriginalPack.tokens.copy(shapes = shapes),
            resolveColors = ::passthroughTestResolveColors,
            surfaceCompiler = { _, _, _, _ ->
                val specs = SurfaceSpecPack(
                    SurfaceSlot.entries.associateWith { slot ->
                        if (slot == SurfaceSlot.Card) {
                            SurfaceSpec(
                                fill = FillSpec.Solid(ColorSpec.Absolute(0xFFFFFFFF)),
                                customModifier = { shape ->
                                    latestCardShape = shape
                                    this
                                },
                            )
                        } else {
                            SurfaceSpec(fill = FillSpec.Solid(ColorSpec.Absolute(0xFFFFFFFF)))
                        }
                    },
                )
                CompiledSurfacePack(specs, specs, testCompiledSemantics(supportsGlass = false))
            },
            previewCard = {},
        )

        val roundedPack = buildHotSwitchPack(
            id = "test_hot_switch_rounded",
            shapes = StyleShapeTokens.fromGeometry(
                xsCorner = 4.dp,
                smallCorner = 8.dp,
                mediumCorner = 12.dp,
                largeCorner = 16.dp,
                groupOuterCorner = 24.dp,
                groupInnerCorner = 4.dp,
                groupItemSpacing = 2.dp,
                bubbleTailCorner = 6.dp,
                cornerCurve = CornerCurve.Circular,
            ),
        )
        val sharpPack = buildHotSwitchPack(
            id = "test_hot_switch_sharp",
            shapes = StyleShapeTokens.fromGeometry(
                xsCorner = 0.dp,
                smallCorner = 0.dp,
                mediumCorner = 0.dp,
                largeCorner = 0.dp,
                groupOuterCorner = 0.dp,
                groupInnerCorner = 0.dp,
                groupItemSpacing = 0.dp,
                bubbleTailCorner = 0.dp,
                cornerCurve = CornerCurve.Circular,
            ),
        )

        var activePack by mutableStateOf(roundedPack)
        compose.setContent {
            MioTheme(styleKit = activePack, darkTheme = false) {
                Box(modifier = Modifier.background(Color.Magenta)) {
                    CardGroup(
                        modifier = Modifier
                            .width(200.dp)
                            .testTag("hot_switch_shell"),
                        outerCorner = 24.dp,
                    ) {
                        item(headlineContent = { Text("热切圆角验证") })
                    }
                }
            }
        }
        compose.waitForIdle()

        val probeSize = Size(200f, 100f)
        val probeDensity = Density(1f)
        val roundedOutline = requireNotNull(latestCardShape)
            .createOutline(probeSize, LayoutDirection.Ltr, probeDensity)
        assertTrue(
            "Rounded pack must emit Outline.Rounded with corner > 20f, got $roundedOutline",
            roundedOutline is Outline.Rounded && roundedOutline.roundRect.topLeftCornerRadius.x > 20f,
        )
        val beforeCornerPixel = compose.onNodeWithTag("hot_switch_shell").captureToImage().toPixelMap()[1, 1]
        assertEquals("Rounded corner [1,1] must reveal Magenta backdrop (red)", Color.Magenta.red, beforeCornerPixel.red, 0.03f)
        assertEquals("Rounded corner [1,1] must reveal Magenta backdrop (green)", Color.Magenta.green, beforeCornerPixel.green, 0.03f)
        assertEquals("Rounded corner [1,1] must reveal Magenta backdrop (blue)", Color.Magenta.blue, beforeCornerPixel.blue, 0.03f)

        compose.runOnIdle { activePack = sharpPack }
        compose.waitForIdle()

        val sharpOutline = requireNotNull(latestCardShape)
            .createOutline(probeSize, LayoutDirection.Ltr, probeDensity)
        assertTrue(
            "Hot-switching to 0dp sharp geometry with same CornerCurve.Circular must recompute Outline.Rectangle, got $sharpOutline",
            sharpOutline is Outline.Rectangle,
        )
        val afterCornerPixel = compose.onNodeWithTag("hot_switch_shell").captureToImage().toPixelMap()[1, 1]
        assertEquals("Sharp corner [1,1] must paint solid White card surface (red)", Color.White.red, afterCornerPixel.red, 0.03f)
        assertEquals("Sharp corner [1,1] must paint solid White card surface (green)", Color.White.green, afterCornerPixel.green, 0.03f)
        assertEquals("Sharp corner [1,1] must paint solid White card surface (blue)", Color.White.blue, afterCornerPixel.blue, 0.03f)
    }
}

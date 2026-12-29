package com.mine.mio.core.designsystem.component

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ButtonColors
import androidx.compose.material3.CheckboxColors
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButtonColors
import androidx.compose.material3.ModalBottomSheetProperties
import androidx.compose.material3.RadioButtonColors
import androidx.compose.material3.SheetState
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.DialogProperties
import com.kyant.backdrop.Backdrop
import com.mine.mio.core.designsystem.icon.LocalMioIconPack
import com.mine.mio.core.designsystem.icon.MioIconKey
import com.mine.mio.core.designsystem.theme.ColorPolicy
import com.mine.mio.core.designsystem.theme.MioTheme
import com.mine.mio.core.designsystem.theme.style.ChromeBlurTarget
import com.mine.mio.core.designsystem.theme.style.ColorSpec
import com.mine.mio.core.designsystem.theme.style.CompiledSurfacePack
import com.mine.mio.core.designsystem.theme.style.DefaultControlRenderer
import com.mine.mio.core.designsystem.theme.style.FillSpec
import com.mine.mio.core.designsystem.theme.style.MioControlRenderer
import com.mine.mio.core.designsystem.theme.style.PreferenceSuspensions
import com.mine.mio.core.designsystem.theme.style.ShadowLayerSpec
import com.mine.mio.core.designsystem.theme.style.StrokeSpec
import com.mine.mio.core.designsystem.theme.style.StylePack
import com.mine.mio.core.designsystem.theme.style.StylePackTokens
import com.mine.mio.core.designsystem.theme.style.StylePacksTestBootstrapRule
import com.mine.mio.core.designsystem.theme.style.StyleShapeTokens
import com.mine.mio.core.designsystem.theme.style.StyleTuningSchema
import com.mine.mio.core.designsystem.theme.style.SurfaceSlot
import com.mine.mio.core.designsystem.theme.style.SurfaceSpec
import com.mine.mio.core.designsystem.theme.style.SurfaceSpecPack
import com.mine.mio.core.designsystem.theme.style.packs.liquidglass.LiquidGlassControlRenderer
import com.mine.mio.core.designsystem.theme.style.packs.m3e.M3eControlRenderer
import com.mine.mio.core.designsystem.theme.style.packs.m3e.M3ePack
import com.mine.mio.core.designsystem.theme.style.packs.neumorphism.NeumorphismControlRenderer
import com.mine.mio.core.designsystem.theme.style.packs.neumorphism.NeumorphismPack
import com.mine.mio.core.designsystem.theme.style.passthroughTestResolveColors
import com.mine.mio.core.designsystem.theme.style.testCompiledSemantics
import com.mine.mio.core.model.ModelInfo
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * T10 真入口验证：
 * 1. `MioAlertDialog` / `MioModalBottomSheet` 真实挂载 `Modifier.surface(SurfaceSlot.DialogSurface, overlayShape)`，
 *    消费自定义 `overlay` 形状（`RectangleShape`）与 2dp 硬黑框 + 4dp 硬偏移阴影；
 * 2. `LocalNavForeground = false` 后台隐藏守卫不回归；
 * 3. `MioControlRenderer` 全插槽拦截全部扩展控件与容器；
 * 4. 纯新拟态 / 液态玻璃 / M3E 分组卡片、输入框与分段页签策略仅由各自 `controlRenderer` 独立驱动。
 */
@OptIn(ExperimentalMaterial3Api::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class MioDialogAndSheetSurfaceTest {

    private val bootstrap = StylePacksTestBootstrapRule()
    private val compose = createComposeRule()

    @get:Rule
    val rules: RuleChain = RuleChain.outerRule(bootstrap).around(compose)

    private fun buildHardPixelPack(
        id: String = "test_hard_pixel_pack",
        controlRenderer: MioControlRenderer = DefaultControlRenderer(),
        onDialogSurfaceApplied: ((Shape) -> Unit)? = null,
        onCardSurfaceApplied: ((Any, Shape) -> Unit)? = null,
        onControlInsetApplied: ((Any, Shape) -> Unit)? = null,
    ): StylePack {
        val sharp = com.mine.mio.core.designsystem.theme.style.packs.original.MioOriginalPack.tokens.shapes.copy(
            container = RectangleShape,
            control = RectangleShape,
            pill = RectangleShape,
            avatar = RectangleShape,
            bubble = RectangleShape,
            overlay = RectangleShape,
        )
        return StylePack(
            id = id,
            label = "Hard Pixel Test Pack",
            description = "0dp sharp corners with 2dp black border and 4dp hard offset shadow",
            colorPolicy = ColorPolicy.Full,
            tuningSchema = StyleTuningSchema.Empty,
            suspensions = PreferenceSuspensions.None,
            chromeBlurTarget = ChromeBlurTarget.None,
            tokens = com.mine.mio.core.designsystem.theme.style.packs.original.MioOriginalPack.tokens.copy(shapes = sharp),
            controlRenderer = controlRenderer,
            resolveColors = ::passthroughTestResolveColors,
            surfaceCompiler = { _, _, _, _ ->
                val defaultSpec = SurfaceSpec(
                    fill = FillSpec.Solid(ColorSpec.Absolute(0xFFFFFFFF)),
                    stroke = StrokeSpec(widthDp = 2f, color = ColorSpec.Absolute(0xFF000000)),
                )
                val dialogCustomMod: (@Composable Modifier.(Shape) -> Modifier)? = if (onDialogSurfaceApplied != null) {
                    { s -> onDialogSurfaceApplied(s); this }
                } else {
                    null
                }
                val cardCustomMod: (@Composable Modifier.(Shape) -> Modifier)? = if (onCardSurfaceApplied != null) {
                    { s -> onCardSurfaceApplied(remember { Any() }, s); this }
                } else {
                    null
                }
                val insetCustomMod: (@Composable Modifier.(Shape) -> Modifier)? = if (onControlInsetApplied != null) {
                    { s -> onControlInsetApplied(remember { Any() }, s); this }
                } else {
                    null
                }
                val dialogSpec = SurfaceSpec(
                    fill = FillSpec.Solid(ColorSpec.Absolute(0xFFFFFFFF)),
                    stroke = StrokeSpec(widthDp = 2f, color = ColorSpec.Absolute(0xFF000000)),
                    outerShadows = listOf(
                        ShadowLayerSpec(0f, 0f, 4f, 4f, ColorSpec.Absolute(0xFF000000)),
                    ),
                    customModifier = dialogCustomMod,
                )
                val cardSpec = defaultSpec.copy(customModifier = cardCustomMod)
                val insetSpec = SurfaceSpec(
                    fill = FillSpec.Solid(ColorSpec.Absolute(0xFFEEEEEE)),
                    stroke = StrokeSpec(widthDp = 2f, color = ColorSpec.Absolute(0xFF000000)),
                    customModifier = insetCustomMod,
                )
                val specPack = SurfaceSpecPack(
                    SurfaceSlot.entries.associateWith { slot ->
                        when (slot) {
                            SurfaceSlot.DialogSurface -> dialogSpec
                            SurfaceSlot.Card -> cardSpec
                            SurfaceSlot.ControlInset -> insetSpec
                            else -> defaultSpec
                        }
                    },
                )
                CompiledSurfacePack(specPack, specPack, testCompiledSemantics(supportsGlass = false))
            },
            previewCard = {},
        )
    }

    @Test
    fun mioAlertDialogConsumesCustomOverlayShapeAndDialogSurfaceStrokeAndShadow() {
        val appliedShapes = mutableListOf<Shape>()
        val pack = buildHardPixelPack(onDialogSurfaceApplied = { appliedShapes += it })
        var confirmClicks = 0

        compose.setContent {
            MioTheme(styleKit = pack, darkTheme = false) {
                MioAlertDialog(
                    onDismissRequest = {},
                    modifier = Modifier.testTag("t10_alert_dialog"),
                    title = { Text("硬边框弹窗") },
                    text = { Text("验证 DialogSurface 与 overlay 直角") },
                    confirmButton = { MioTextButton(onClick = { confirmClicks += 1 }) { Text("确认操作") } },
                )
            }
        }
        compose.waitForIdle()

        compose.onNodeWithText("硬边框弹窗").assertIsDisplayed()
        compose.onNodeWithText("验证 DialogSurface 与 overlay 直角").assertIsDisplayed()
        assertTrue("MioAlertDialog must apply Modifier.surface(DialogSurface, overlayShape)", appliedShapes.isNotEmpty())
        assertTrue("MioAlertDialog must consume overlay=RectangleShape, got $appliedShapes", appliedShapes.all { it == RectangleShape })

        val pixels = compose.onNodeWithTag("t10_alert_dialog").captureToImage().toPixelMap()
        val topLeft = pixels[0, 0]
        assertTrue("Top-left pixel of sharp 2dp black border must be solid black, got $topLeft", isSolidBlack(topLeft))
        val topMid = pixels[pixels.width / 2, 0]
        assertTrue("Top border pixel must be solid black from DialogSurface stroke, got $topMid", isSolidBlack(topMid))

        compose.onNodeWithText("确认操作").performClick()
        assertEquals(1, confirmClicks)
    }

    @Test
    fun mioModalBottomSheetConsumesCustomOverlayShapeAndDialogSurfaceStrokeAndShadow() {
        val appliedShapes = mutableListOf<Shape>()
        val pack = buildHardPixelPack(onDialogSurfaceApplied = { appliedShapes += it })

        compose.setContent {
            MioTheme(styleKit = pack, darkTheme = false) {
                MioModalBottomSheet(
                    onDismissRequest = {},
                    modifier = Modifier.testTag("t10_bottom_sheet"),
                    sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
                ) {
                    Box(modifier = Modifier.fillMaxWidth().padding(24.dp)) { Text("硬边框底抽屉") }
                }
            }
        }
        compose.waitForIdle()

        compose.onNodeWithText("硬边框底抽屉").assertIsDisplayed()
        assertTrue("MioModalBottomSheet must apply Modifier.surface(DialogSurface, overlayShape)", appliedShapes.isNotEmpty())
        assertTrue("MioModalBottomSheet must consume overlay=RectangleShape, got $appliedShapes", appliedShapes.all { it == RectangleShape })

        val pixels = compose.onNodeWithTag("t10_bottom_sheet").captureToImage().toPixelMap()
        val topLeft = pixels[0, 0]
        assertTrue("Top-left pixel of sharp 2dp black border sheet must be solid black, got $topLeft", isSolidBlack(topLeft))
    }

    @Test
    fun mioAlertDialogAndSheetRespectLocalNavForegroundGuard() {
        var foreground by mutableStateOf(false)
        val appliedShapes = mutableListOf<Shape>()
        val pack = buildHardPixelPack(onDialogSurfaceApplied = { appliedShapes += it })

        compose.setContent {
            CompositionLocalProvider(LocalNavForeground provides foreground) {
                MioTheme(styleKit = pack, darkTheme = false) {
                    MioAlertDialog(
                        onDismissRequest = {},
                        confirmButton = { MioTextButton(onClick = {}) { Text("确定") } },
                        text = { Text("后台自动隐藏弹窗") },
                    )
                    MioModalBottomSheet(onDismissRequest = {}) { Text("后台自动隐藏抽屉") }
                }
            }
        }
        compose.waitForIdle()

        assertEquals(0, compose.onAllNodesWithText("后台自动隐藏弹窗").fetchSemanticsNodes().size)
        assertEquals(0, compose.onAllNodesWithText("后台自动隐藏抽屉").fetchSemanticsNodes().size)
        assertTrue("Background route must not invoke DialogSurface", appliedShapes.isEmpty())

        compose.runOnIdle { foreground = true }
        compose.waitForIdle()

        assertEquals(1, compose.onAllNodesWithText("后台自动隐藏弹窗").fetchSemanticsNodes().size)
        assertEquals(1, compose.onAllNodesWithText("后台自动隐藏抽屉").fetchSemanticsNodes().size)
        assertTrue(appliedShapes.isNotEmpty())
    }

    @Test
    @Config(sdk = [36], qualifiers = "w412dp-h1400dp-xhdpi")
    fun customControlRendererInterceptsAllExtendedControlsAndContainers() {
        val invokedSlots = linkedSetOf<String>()
        val spyRenderer = SpyControlRenderer(invokedSlots)
        val pack = buildHardPixelPack(controlRenderer = spyRenderer)
        var textButtonClicks = 0
        var iconButtonClicks = 0
        var filledIconClicks = 0
        var checked by mutableStateOf(false)
        var radioSelected by mutableStateOf(false)
        var selectedTab by mutableIntStateOf(0)
        var cardClicked = false
        var showDialog by mutableStateOf(true)
        var showSheet by mutableStateOf(true)

        compose.setContent {
            MioTheme(styleKit = pack, darkTheme = false) {
                var fieldText by remember { mutableStateOf("hello") }
                Column(
                    modifier = Modifier.fillMaxWidth().verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    MioTextButton(onClick = { textButtonClicks += 1 }, modifier = Modifier.testTag("spy_text_btn")) { Text("文本按钮") }
                    MioIconButton(onClick = { iconButtonClicks += 1 }, modifier = Modifier.testTag("spy_icon_btn")) {
                        Icon(LocalMioIconPack.current.resolve(MioIconKey.Check), contentDescription = "图标按钮")
                    }
                    MioFilledIconButton(onClick = { filledIconClicks += 1 }, modifier = Modifier.testTag("spy_filled_icon_btn")) {
                        Icon(LocalMioIconPack.current.resolve(MioIconKey.Check), contentDescription = "实底图标按钮")
                    }
                    MioCheckbox(checked = checked, onCheckedChange = { checked = it }, modifier = Modifier.testTag("spy_checkbox"))
                    MioRadioButton(selected = radioSelected, onClick = { radioSelected = true }, modifier = Modifier.testTag("spy_radio"))
                    MioDivider(modifier = Modifier.fillMaxWidth().testTag("spy_divider"))
                    MioCircularProgressIndicator(progress = { 0.6f }, modifier = Modifier.size(24.dp))
                    MioLinearProgressIndicator(progress = { 0.4f }, modifier = Modifier.fillMaxWidth())
                    EditorTextField(label = "字段标签", value = fieldText, onValueChange = { fieldText = it })
                    CardGroup(title = { Text("分组标题") }) {
                        item(onClick = { cardClicked = true }, headlineContent = { Text("分组条目") })
                    }
                    SegmentTabRow(tabs = listOf("页签一", "页签二"), selected = selectedTab, onSelect = { selectedTab = it })
                    ValuePill(text = "胶囊值")
                    MioAccentIndicator()
                    EntityCard(title = "实体卡片", onClick = {}, grouped = true, isFirst = true, isLast = false)
                    ModelCard(
                        model = ModelInfo(
                            id = "m1",
                            wireId = "gpt-4o",
                            name = "GPT-4o",
                            providerId = "p1",
                            providerName = "OpenAI",
                        ),
                        onClick = {},
                    )
                }
                if (showDialog) {
                    MioAlertDialog(
                        onDismissRequest = { showDialog = false },
                        confirmButton = { MioTextButton(onClick = { showDialog = false }) { Text("好") } },
                        text = { Text("插槽弹窗") },
                    )
                }
                if (showSheet) {
                    MioModalBottomSheet(onDismissRequest = { showSheet = false }) { Text("插槽底抽屉") }
                }
            }
        }
        compose.waitForIdle()

        val expectedSlots = setOf(
            "TextButton", "IconButton", "FilledIconButton", "Checkbox", "RadioButton",
            "Divider", "CircularProgressIndicator", "LinearProgressIndicator", "TextFieldFrame",
            "AlertDialog", "ModalBottomSheet", "CardGroup", "SegmentTabRow",
            "ValuePill", "AccentIndicator", "groupedCardShape",
        )
        assertEquals("Missing MioControlRenderer sockets: ${expectedSlots - invokedSlots}", expectedSlots, invokedSlots)

        compose.runOnIdle { showDialog = false; showSheet = false }
        compose.waitForIdle()

        compose.onNodeWithTag("spy_text_btn").performClick()
        compose.onNodeWithTag("spy_icon_btn").performClick()
        compose.onNodeWithTag("spy_filled_icon_btn").performClick()
        compose.onNodeWithTag("spy_checkbox").performClick()
        compose.onNodeWithTag("spy_radio").performClick()
        compose.onNodeWithText("分组条目").performClick()
        compose.onNodeWithText("页签二").performClick()
        compose.waitForIdle()

        assertEquals(1, textButtonClicks)
        assertEquals(1, iconButtonClicks)
        assertEquals(1, filledIconClicks)
        assertTrue(checked)
        assertTrue(radioSelected)
        assertTrue(cardClicked)
        assertEquals(1, selectedTab)
    }

    @Test
    fun neumorphismAndM3eVisualStrategiesAreDrivenIndependentlyByControlRenderer() {
        val neuCardNodes = linkedMapOf<Any, Shape>()
        val m3eCardNodes = linkedMapOf<Any, Shape>()
        val lgCardNodes = linkedMapOf<Any, Shape>()
        val neuFieldInsets = linkedMapOf<Any, Shape>()
        val m3eFieldInsets = linkedMapOf<Any, Shape>()
        val neuTabInsets = linkedMapOf<Any, Shape>()
        val m3eTabInsets = linkedMapOf<Any, Shape>()

        // Identical base StylePack tokens/surfaceCompiler — ONLY controlRenderer differs.
        val neuCardPack = buildHardPixelPack("t_neu_c", NeumorphismControlRenderer, onCardSurfaceApplied = { k, s -> neuCardNodes[k] = s })
        val m3eCardPack = buildHardPixelPack("t_m3e_c", M3eControlRenderer, onCardSurfaceApplied = { k, s -> m3eCardNodes[k] = s })
        val lgCardPack = buildHardPixelPack("t_lg_c", LiquidGlassControlRenderer, onCardSurfaceApplied = { k, s -> lgCardNodes[k] = s })
        val neuFieldPack = buildHardPixelPack("t_neu_f", NeumorphismControlRenderer, onControlInsetApplied = { k, s -> neuFieldInsets[k] = s })
        val m3eFieldPack = buildHardPixelPack("t_m3e_f", M3eControlRenderer, onControlInsetApplied = { k, s -> m3eFieldInsets[k] = s })
        val neuTabPack = buildHardPixelPack("t_neu_t", NeumorphismControlRenderer, onControlInsetApplied = { k, s -> neuTabInsets[k] = s })
        val m3eTabPack = buildHardPixelPack("t_m3e_t", M3eControlRenderer, onControlInsetApplied = { k, s -> m3eTabInsets[k] = s })

        compose.setContent {
            Column {
                MioTheme(styleKit = neuCardPack, darkTheme = false) {
                    CardGroup { item(headlineContent = { Text("N1") }); item(headlineContent = { Text("N2") }) }
                }
                MioTheme(styleKit = m3eCardPack, darkTheme = false) {
                    CardGroup { item(headlineContent = { Text("M1") }); item(headlineContent = { Text("M2") }) }
                }
                MioTheme(styleKit = lgCardPack, darkTheme = false) {
                    CardGroup { item(headlineContent = { Text("L1") }); item(headlineContent = { Text("L2") }) }
                }
                MioTheme(styleKit = neuFieldPack, darkTheme = false) {
                    EditorTextField(label = "新拟态输入", value = "", onValueChange = {})
                }
                MioTheme(styleKit = m3eFieldPack, darkTheme = false) {
                    EditorTextField(label = "M3E输入", value = "", onValueChange = {})
                }
                MioTheme(styleKit = neuTabPack, darkTheme = false) {
                    SegmentTabRow(tabs = listOf("A", "B"), selected = 0, onSelect = {})
                }
                MioTheme(styleKit = m3eTabPack, darkTheme = false) {
                    SegmentTabRow(tabs = listOf("C", "D"), selected = 0, onSelect = {})
                }
            }
        }
        compose.waitForIdle()

        assertEquals("Neumorphism CardGroup must use 1 unified SurfaceSlot.Card shell", 1, neuCardNodes.size)
        assertEquals("LiquidGlass CardGroup must use 1 unified SurfaceSlot.Card shell", 1, lgCardNodes.size)
        assertEquals("M3E CardGroup must render 2 split SurfaceSlot.Card nodes", 2, m3eCardNodes.size)
        assertTrue("Neumorphism EditorTextField must use ControlInset well", neuFieldInsets.isNotEmpty())
        assertTrue("M3E EditorTextField must not use ControlInset well", m3eFieldInsets.isEmpty())
        assertTrue("Neumorphism SegmentTabRow must use ControlInset track", neuTabInsets.isNotEmpty())
        assertTrue("M3E SegmentTabRow must not use ControlInset track", m3eTabInsets.isEmpty())
        assertFalse(NeumorphismPack.controlRenderer === M3ePack.controlRenderer)
    }

    private fun isSolidBlack(c: Color): Boolean =
        c.alpha > 0.95f && c.red < 0.05f && c.green < 0.05f && c.blue < 0.05f
}

@OptIn(ExperimentalMaterial3Api::class)
private class SpyControlRenderer(private val hits: MutableSet<String>) : DefaultControlRenderer() {
    @Composable
    override fun TextButton(onClick: () -> Unit, modifier: Modifier, enabled: Boolean, shape: Shape?, colors: ButtonColors?, contentPadding: PaddingValues, content: @Composable RowScope.() -> Unit) {
        hits += "TextButton"; super.TextButton(onClick, modifier, enabled, shape, colors, contentPadding, content)
    }

    @Composable
    override fun IconButton(onClick: () -> Unit, modifier: Modifier, enabled: Boolean, colors: IconButtonColors?, content: @Composable () -> Unit) {
        hits += "IconButton"; super.IconButton(onClick, modifier, enabled, colors, content)
    }

    @Composable
    override fun FilledIconButton(onClick: () -> Unit, modifier: Modifier, enabled: Boolean, active: Boolean, shape: Shape?, colors: IconButtonColors?, content: @Composable () -> Unit) {
        hits += "FilledIconButton"; super.FilledIconButton(onClick, modifier, enabled, active, shape, colors, content)
    }

    @Composable
    override fun Checkbox(checked: Boolean, onCheckedChange: ((Boolean) -> Unit)?, modifier: Modifier, enabled: Boolean, colors: CheckboxColors?) {
        hits += "Checkbox"; super.Checkbox(checked, onCheckedChange, modifier, enabled, colors)
    }

    @Composable
    override fun RadioButton(selected: Boolean, onClick: (() -> Unit)?, modifier: Modifier, enabled: Boolean, colors: RadioButtonColors?) {
        hits += "RadioButton"; super.RadioButton(selected, onClick, modifier, enabled, colors)
    }

    @Composable
    override fun Divider(modifier: Modifier, thickness: Dp, color: Color) {
        hits += "Divider"; super.Divider(modifier, thickness, color)
    }

    @Composable
    override fun CircularProgressIndicator(progress: (() -> Float)?, modifier: Modifier, color: Color, strokeWidth: Dp, trackColor: Color) {
        hits += "CircularProgressIndicator"; super.CircularProgressIndicator(progress, modifier, color, strokeWidth, trackColor)
    }

    @Composable
    override fun LinearProgressIndicator(progress: (() -> Float)?, modifier: Modifier, color: Color, trackColor: Color) {
        hits += "LinearProgressIndicator"; super.LinearProgressIndicator(progress, modifier, color, trackColor)
    }

    @Composable
    override fun TextFieldFrame(
        modifier: Modifier, label: String?, labelStyle: TextStyle?, supportingText: String?, isError: Boolean, shape: Shape?,
        content: @Composable (Modifier, (@Composable () -> Unit)?, (@Composable () -> Unit)?) -> Unit,
    ) {
        hits += "TextFieldFrame"; super.TextFieldFrame(modifier, label, labelStyle, supportingText, isError, shape, content)
    }

    @Composable
    override fun AlertDialog(
        onDismissRequest: () -> Unit, confirmButton: @Composable () -> Unit, modifier: Modifier,
        dismissButton: (@Composable () -> Unit)?, icon: (@Composable () -> Unit)?,
        title: (@Composable () -> Unit)?, text: (@Composable () -> Unit)?, shape: Shape?, properties: DialogProperties,
    ) {
        hits += "AlertDialog"; super.AlertDialog(onDismissRequest, confirmButton, modifier, dismissButton, icon, title, text, shape, properties)
    }

    @Composable
    override fun ModalBottomSheet(
        onDismissRequest: () -> Unit, modifier: Modifier, sheetState: SheetState?, shape: Shape?,
        containerColor: Color?, dragHandle: (@Composable () -> Unit)?,
        contentWindowInsets: (@Composable () -> WindowInsets)?, properties: ModalBottomSheetProperties,
        content: @Composable ColumnScope.() -> Unit,
    ) {
        hits += "ModalBottomSheet"
        super.ModalBottomSheet(onDismissRequest, modifier, sheetState, shape, containerColor, dragHandle, contentWindowInsets, properties, content)
    }

    @Composable
    override fun CardGroup(modifier: Modifier, title: (@Composable () -> Unit)?, titleAction: (@Composable () -> Unit)?, outerCorner: Dp?, content: CardGroupScope.() -> Unit) {
        hits += "CardGroup"; super.CardGroup(modifier, title, titleAction, outerCorner, content)
    }

    @Composable
    override fun SegmentTabRow(
        tabs: List<String>, selected: Int, onSelect: (Int) -> Unit, modifier: Modifier, maxVisible: Int,
        position: State<Float>?, onPositionDrag: ((Float) -> Unit)?, onPositionDragEnd: ((Int) -> Unit)?, glassBackdrop: Backdrop?,
    ) {
        hits += "SegmentTabRow"
        super.SegmentTabRow(tabs, selected, onSelect, modifier, maxVisible, position, onPositionDrag, onPositionDragEnd, glassBackdrop)
    }

    @Composable
    override fun ValuePill(text: String, modifier: Modifier) {
        hits += "ValuePill"; super.ValuePill(text, modifier)
    }

    @Composable
    override fun AccentIndicator(color: Color, modifier: Modifier) {
        hits += "AccentIndicator"; super.AccentIndicator(color, modifier)
    }

    @Composable
    override fun groupedCardShape(grouped: Boolean, isFirst: Boolean, isLast: Boolean, isPressed: Boolean): Shape {
        hits += "groupedCardShape"; return super.groupedCardShape(grouped, isFirst, isLast, isPressed)
    }
}

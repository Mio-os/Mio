package com.mine.mio.core.designsystem.component

import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MenuItemColors
import androidx.compose.material3.Text
import androidx.compose.material3.TimePickerState
import androidx.compose.material3.rememberDatePickerState
import androidx.compose.material3.rememberTimePickerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.DpOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.window.PopupProperties
import com.mine.mio.core.designsystem.theme.style.MioCompositeRenderer
import com.mine.mio.core.designsystem.theme.style.MioControlRenderer
import dev.chrisbanes.haze.HazeState
import com.mine.mio.core.designsystem.icon.MioIconKey
import com.mine.mio.core.designsystem.icon.MioIconPack
import com.mine.mio.core.designsystem.theme.ColorPolicy
import com.mine.mio.core.designsystem.theme.ProvideMioStyleHost
import com.mine.mio.core.designsystem.theme.ResolvedStyleColors
import com.mine.mio.core.designsystem.theme.resolveInkSlots
import com.mine.mio.core.designsystem.theme.style.ChromeBlurTarget
import com.mine.mio.core.designsystem.theme.style.ColorSpec
import com.mine.mio.core.designsystem.theme.style.CompiledSurfacePack
import com.mine.mio.core.designsystem.theme.style.DesignSystemFakeBootstrapRule
import com.mine.mio.core.designsystem.theme.style.DesignSystemTestFixtures
import com.mine.mio.core.designsystem.theme.style.FillSpec
import com.mine.mio.core.designsystem.theme.style.MotionParadigm
import com.mine.mio.core.designsystem.theme.style.ShadowLayerSpec
import com.mine.mio.core.designsystem.theme.style.StrokeSpec
import com.mine.mio.core.designsystem.theme.style.StyleMotionTokens
import com.mine.mio.core.designsystem.theme.style.StyleNavTransitions
import com.mine.mio.core.designsystem.theme.style.StylePack
import com.mine.mio.core.designsystem.theme.style.StylePackRegistry
import com.mine.mio.core.designsystem.theme.style.StylePackTokens
import com.mine.mio.core.designsystem.theme.style.StyleShapeTokens
import com.mine.mio.core.designsystem.theme.style.StyleTuningSchema
import com.mine.mio.core.designsystem.theme.style.SurfaceFill
import com.mine.mio.core.designsystem.theme.style.SurfaceSlot
import com.mine.mio.core.designsystem.theme.style.SurfaceSpec
import com.mine.mio.core.designsystem.theme.style.SurfaceSpecPack
import com.mine.mio.core.designsystem.theme.style.SurfaceStroke
import com.mine.mio.core.designsystem.theme.style.SurfaceStyle
import com.mine.mio.core.designsystem.theme.style.TestChatStageRenderer
import com.mine.mio.core.designsystem.theme.style.TestCompositeRenderer
import com.mine.mio.core.designsystem.theme.style.TestControlRenderer
import com.mine.mio.core.designsystem.theme.style.TestIconPack
import com.mine.mio.core.designsystem.theme.style.TestPageChromeRenderer
import com.mine.mio.core.designsystem.theme.style.colorSwatchSurface
import com.mine.mio.core.designsystem.theme.style.dataTrackSurface
import com.mine.mio.core.designsystem.theme.style.mediaScrimSurface
import com.mine.mio.core.designsystem.theme.style.outlinedTransparentSurface
import com.mine.mio.core.designsystem.theme.style.pageCanvasSurface
import com.mine.mio.core.designsystem.theme.textColors
import com.mine.mio.core.model.EffectSettings
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.rules.RuleChain
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@OptIn(ExperimentalMaterial3Api::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], qualifiers = "w412dp-h915dp-xhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class MioThinPrimitivesTest {

    private val bootstrap = DesignSystemFakeBootstrapRule()
    private val compose = createComposeRule()

    @get:Rule
    val ruleChain: RuleChain = RuleChain.outerRule(bootstrap).around(compose)

    private fun withRegisteredTestPack(
        id: String,
        iconPack: MioIconPack? = null,
        controlRenderer: MioControlRenderer? = null,
        compositeRenderer: MioCompositeRenderer? = null,
        motionParadigm: MotionParadigm = MotionParadigm.Smooth,
        onDialogSurfaceApplied: ((Shape) -> Unit)? = null,
        block: (EffectSettings) -> Unit,
    ) {
        val sharp = DesignSystemTestFixtures.fakeShapes(
            xsCorner = 0.dp,
            smallCorner = 0.dp,
            mediumCorner = 0.dp,
            largeCorner = 0.dp,
            groupOuterCorner = 0.dp,
            groupInnerCorner = 0.dp,
            bubbleTailCorner = 0.dp,
        )
        val basePack = StylePack(
            id = id,
            label = "Thin Primitives Test Pack",
            description = "Sharp 0dp pack with 2dp black stroke for T15 verification",
            colorPolicy = ColorPolicy.Full,
            capabilities = emptySet(),
            tuningSchema = StyleTuningSchema.Empty,
            tokens = DesignSystemTestFixtures.fakeTokens(
                shapes = sharp,
                motion = DesignSystemTestFixtures.fakeMotion(
                    paradigm = motionParadigm,
                    colorTransitionMs = 0,
                    navTransitions = StyleNavTransitions.Instant,
                ),
            ),
            chromeBlurTarget = ChromeBlurTarget.None,
            iconPack = iconPack ?: TestIconPack(),
            controlRenderer = controlRenderer ?: TestControlRenderer(),
            compositeRenderer = compositeRenderer ?: TestCompositeRenderer(),
            chromeRenderer = TestPageChromeRenderer(),
            chatStageRenderer = TestChatStageRenderer(),
            resolveColors = { baseInput, _ ->
                val resolvedText = textColors(baseInput.scheme, baseInput.extendColors)
                ResolvedStyleColors(
                    colorScheme = baseInput.scheme,
                    textColors = resolvedText,
                    extendColors = baseInput.extendColors,
                    codeHighlightColors = baseInput.codeHighlightColors,
                    flow = baseInput.flow,
                    ink = resolveInkSlots(baseInput.ink, baseInput.isDark, resolvedText.primary, resolvedText.secondary),
                    namedColors = emptyMap(),
                )
            },
            surfaceCompiler = { _, _, _, _ ->
                val dialogCustomMod: (@Composable Modifier.(Shape) -> Modifier)? =
                    if (onDialogSurfaceApplied != null) {
                        { s -> onDialogSurfaceApplied(s); this }
                    } else {
                        null
                    }
                val defaultSpec = SurfaceSpec(
                    fill = FillSpec.Solid(ColorSpec.Absolute(0xFFFFFFFF)),
                    stroke = StrokeSpec(widthDp = 2f, color = ColorSpec.Absolute(0xFF000000)),
                )
                val dialogSpec = SurfaceSpec(
                    fill = FillSpec.Solid(ColorSpec.Absolute(0xFFFFFFFF)),
                    stroke = StrokeSpec(widthDp = 2f, color = ColorSpec.Absolute(0xFF000000)),
                    outerShadows = listOf(
                        ShadowLayerSpec(0f, 0f, 4f, 4f, ColorSpec.Absolute(0xFF000000)),
                    ),
                    customModifier = dialogCustomMod,
                )
                val specPack = SurfaceSpecPack(
                    SurfaceSlot.entries.associateWith { slot ->
                        if (slot == SurfaceSlot.DialogSurface) dialogSpec else defaultSpec
                    },
                )
                CompiledSurfacePack(specPack, specPack, DesignSystemTestFixtures.fakeSemantics(supportsGlass = false))
            },
            previewCard = { _ -> },
        )
        StylePackRegistry.register(basePack)
        try {
            block(EffectSettings(styleKitId = id))
        } finally {
            StylePackRegistry.unregister(id)
        }
    }

    @Test
    fun t15_localNavForegroundFalseBlocksMioDialogDatePickerTimePickerAndDropdownMenu() {
        var foreground by mutableStateOf(false)
        val appliedDialogShapes = mutableListOf<Shape>()

        withRegisteredTestPack(
            id = "t15_foreground_guard_pack",
            onDialogSurfaceApplied = { appliedDialogShapes += it },
        ) { effectSettings ->
            compose.setContent {
                CompositionLocalProvider(LocalNavForeground provides foreground) {
                    ProvideMioStyleHost(effectSettings = effectSettings, isDark = false) {
                        val dateState = rememberDatePickerState(initialSelectedDateMillis = 1_700_000_000_000L)
                        val timeState = rememberTimePickerState(initialHour = 9, initialMinute = 30, is24Hour = true)

                        MioDialog(onDismissRequest = {}) {
                            Text("T15_RAW_DIALOG_BODY")
                        }
                        MioSurfaceDialog(onDismissRequest = {}) {
                            Text("T15_SURFACE_DIALOG_BODY")
                        }
                        MioDatePickerDialog(
                            state = dateState,
                            onDismissRequest = {},
                            onConfirm = {},
                            confirmText = "T15_DATE_OK",
                            dismissText = "T15_DATE_CANCEL",
                        )
                        MioTimePickerDialog(
                            state = timeState,
                            onDismissRequest = {},
                            onConfirm = { _, _ -> },
                            title = "T15_TIME_TITLE",
                            confirmText = "T15_TIME_OK",
                            dismissText = "T15_TIME_CANCEL",
                        )
                        AppPopover(expanded = true, onDismiss = {}) {
                            Box(Modifier.size(1.dp))
                            MioDropdownMenu(expanded = true, onDismissRequest = {}) {
                                MioDropdownMenuItem(text = { Text("T15_DROPDOWN_ITEM") }, onClick = {})
                            }
                        }
                    }
                }
            }
            compose.waitForIdle()

            assertEquals(0, compose.onAllNodesWithText("T15_RAW_DIALOG_BODY").fetchSemanticsNodes().size)
            assertEquals(0, compose.onAllNodesWithText("T15_SURFACE_DIALOG_BODY").fetchSemanticsNodes().size)
            assertEquals(0, compose.onAllNodesWithText("T15_DATE_OK").fetchSemanticsNodes().size)
            assertEquals(0, compose.onAllNodesWithText("T15_TIME_TITLE").fetchSemanticsNodes().size)
            assertEquals(0, compose.onAllNodesWithText("T15_DROPDOWN_ITEM").fetchSemanticsNodes().size)
            assertTrue("No DialogSurface should mount while LocalNavForeground=false", appliedDialogShapes.isEmpty())

            compose.runOnIdle { foreground = true }
            compose.waitForIdle()

            assertEquals(1, compose.onAllNodesWithText("T15_RAW_DIALOG_BODY").fetchSemanticsNodes().size)
            assertEquals(1, compose.onAllNodesWithText("T15_SURFACE_DIALOG_BODY").fetchSemanticsNodes().size)
            assertEquals(1, compose.onAllNodesWithText("T15_DATE_OK").fetchSemanticsNodes().size)
            assertEquals(1, compose.onAllNodesWithText("T15_TIME_TITLE").fetchSemanticsNodes().size)
            assertEquals(1, compose.onAllNodesWithText("T15_DROPDOWN_ITEM").fetchSemanticsNodes().size)
            assertTrue("Dialog/menu overlays must apply DialogSurface when foreground", appliedDialogShapes.isNotEmpty())
            assertTrue("All overlays must consume overlay=RectangleShape", appliedDialogShapes.all { it == RectangleShape })
        }
    }

    @Test
    fun t15_mioDialogAndPickersRenderWithOverlayShapeAndInvokeConfirmDismissCallbacks() {
        var active by mutableStateOf("surface_dialog")
        var surfaceDismissCount = 0
        var confirmedDateMillis: Long? = null
        var dateDismissCount = 0
        var confirmedTime: Pair<Int, Int>? = null
        var timeDismissCount = 0
        val appliedShapes = mutableListOf<Shape>()

        withRegisteredTestPack(
            id = "t15_dialog_pickers_pack",
            onDialogSurfaceApplied = { appliedShapes += it },
        ) { effectSettings ->
            compose.setContent {
                ProvideMioStyleHost(effectSettings = effectSettings, isDark = false) {
                    val dateState = rememberDatePickerState(initialSelectedDateMillis = 1_735_689_600_000L)
                    val timeState = rememberTimePickerState(initialHour = 14, initialMinute = 45, is24Hour = true)

                    when (active) {
                        "surface_dialog" -> MioSurfaceDialog(
                            onDismissRequest = { surfaceDismissCount += 1 },
                            modifier = Modifier.testTag("t15_surface_dialog_box").width(260.dp),
                        ) {
                            Column(modifier = Modifier.padding(16.dp)) {
                                Text("表面弹窗内容")
                                MioTextButton(onClick = { surfaceDismissCount += 1 }) { Text("关闭表面弹窗") }
                            }
                        }
                        "date_picker" -> MioDatePickerDialog(
                            state = dateState,
                            onDismissRequest = { dateDismissCount += 1 },
                            onConfirm = { confirmedDateMillis = it },
                            confirmText = "确认日期",
                            dismissText = "取消日期",
                        )
                        "time_picker" -> MioTimePickerDialog(
                            state = timeState,
                            onDismissRequest = { timeDismissCount += 1 },
                            onConfirm = { h, m -> confirmedTime = h to m },
                            title = "选择执行时间",
                            confirmText = "确认时间",
                            dismissText = "取消时间",
                        )
                    }
                }
            }
            compose.waitForIdle()

            compose.onNodeWithText("表面弹窗内容").assertIsDisplayed()
            val pixels = compose.onNodeWithTag("t15_surface_dialog_box").captureToImage().toPixelMap()
            assertTrue("MioSurfaceDialog must render 2dp black stroke from DialogSurface", isSolidBlack(pixels[0, 0]))
            compose.onNodeWithText("关闭表面弹窗").performClick()
            assertEquals(1, surfaceDismissCount)

            compose.runOnIdle { active = "date_picker" }
            compose.waitForIdle()
            compose.onNodeWithText("确认日期").assertIsDisplayed().performClick()
            compose.waitForIdle()
            assertEquals(1_735_689_600_000L, confirmedDateMillis)
            assertEquals(1, dateDismissCount)

            compose.runOnIdle { active = "time_picker" }
            compose.waitForIdle()
            compose.onNodeWithText("选择执行时间").assertIsDisplayed()
            compose.onNodeWithText("确认时间").assertIsDisplayed().performClick()
            compose.waitForIdle()
            assertEquals(14 to 45, confirmedTime)
            assertEquals(1, timeDismissCount)

            assertTrue(appliedShapes.isNotEmpty())
            assertTrue(appliedShapes.all { it == RectangleShape })
        }
    }

    @Test
    fun t15_mioDropdownMenuAndPickersEnforceFacadeNavForegroundGuardAndDelegate() {
        var foreground by mutableStateOf(false)
        var dropdownCalls = 0
        val itemEnabledCalls = mutableListOf<Boolean>()
        var datePickerCalls = 0
        var timePickerCalls = 0

        val spyControl = object : TestControlRenderer() {
            @Composable
            override fun DropdownMenu(
                expanded: Boolean,
                onDismissRequest: () -> Unit,
                modifier: Modifier,
                offset: DpOffset,
                scrollState: ScrollState?,
                shape: Shape?,
                surfaceSlot: SurfaceSlot,
                hazeState: HazeState?,
                properties: PopupProperties?,
                content: @Composable ColumnScope.() -> Unit,
            ) {
                dropdownCalls += 1
                super.DropdownMenu(expanded, onDismissRequest, modifier, offset, scrollState, shape, surfaceSlot, hazeState, properties, content)
            }

            @Composable
            override fun DropdownMenuItem(
                text: @Composable () -> Unit,
                onClick: () -> Unit,
                modifier: Modifier,
                leadingIcon: (@Composable () -> Unit)?,
                trailingIcon: (@Composable () -> Unit)?,
                enabled: Boolean,
                colors: MenuItemColors?,
                contentPadding: PaddingValues,
                interactionSource: MutableInteractionSource?,
            ) {
                itemEnabledCalls += enabled
                super.DropdownMenuItem(text, onClick, modifier, leadingIcon, trailingIcon, enabled, colors, contentPadding, interactionSource)
            }
        }
        val spyComposite = object : TestCompositeRenderer() {
            @Composable
            override fun DatePickerDialog(
                onDismissRequest: () -> Unit,
                confirmButton: @Composable () -> Unit,
                modifier: Modifier,
                dismissButton: (@Composable () -> Unit)?,
                shape: Shape?,
                properties: DialogProperties,
                content: @Composable ColumnScope.() -> Unit,
            ) {
                datePickerCalls += 1
                super.DatePickerDialog(onDismissRequest, confirmButton, modifier, dismissButton, shape, properties, content)
            }

            @Composable
            override fun TimePickerDialog(
                state: TimePickerState,
                onDismissRequest: () -> Unit,
                onConfirm: (Int, Int) -> Unit,
                modifier: Modifier,
                title: String?,
                confirmText: String?,
                dismissText: String?,
                shape: Shape?,
                properties: DialogProperties,
            ) {
                timePickerCalls += 1
                super.TimePickerDialog(state, onDismissRequest, onConfirm, modifier, title, confirmText, dismissText, shape, properties)
            }
        }

        withRegisteredTestPack(
            id = "t15_facade_guard_pack",
            controlRenderer = spyControl,
            compositeRenderer = spyComposite,
        ) { effectSettings ->
            compose.setContent {
                CompositionLocalProvider(LocalNavForeground provides foreground) {
                    ProvideMioStyleHost(effectSettings = effectSettings, isDark = false) {
                        val dateState = rememberDatePickerState(initialSelectedDateMillis = 1_700_000_000_000L)
                        val timeState = rememberTimePickerState(initialHour = 10, initialMinute = 15, is24Hour = true)
                        MioDatePickerDialog(state = dateState, onDismissRequest = {}, onConfirm = {})
                        MioTimePickerDialog(state = timeState, onDismissRequest = {}, onConfirm = { _, _ -> })
                        AppPopover(expanded = true, onDismiss = {}) {
                            Box(Modifier.size(24.dp))
                            MioDropdownMenu(expanded = true, onDismissRequest = {}) {
                                MioDropdownMenuItem(text = { Text("可用菜单项") }, onClick = {})
                                MioDropdownMenuItem(text = { Text("禁用菜单项") }, enabled = false, onClick = {})
                            }
                        }
                    }
                }
            }
            compose.waitForIdle()

            assertEquals("LocalNavForeground=false 时 MioDropdownMenu 必须在门面层拦截，不得调用 controlRenderer", 0, dropdownCalls)
            assertEquals("LocalNavForeground=false 时 MioDatePickerDialog 必须在门面层拦截，不得调用 compositeRenderer", 0, datePickerCalls)
            assertEquals("LocalNavForeground=false 时 MioTimePickerDialog 必须在门面层拦截，不得调用 compositeRenderer", 0, timePickerCalls)

            compose.runOnIdle { foreground = true }
            compose.waitForIdle()

            assertTrue("切回前台后 MioDropdownMenu 应转发至 controlRenderer", dropdownCalls > 0)
            assertTrue("切回前台后 MioDatePickerDialog 应转发至 compositeRenderer", datePickerCalls > 0)
            assertTrue("切回前台后 MioTimePickerDialog 应转发至 compositeRenderer", timePickerCalls > 0)
            assertEquals(listOf(true, false), itemEnabledCalls)
        }
    }

    @Test
    fun t15_mioScrollableTabRowAndMioTabSwitchSelectionUnderStyleHost() {
        var selectedIndex by mutableIntStateOf(0)
        val tabTitles = listOf("人设", "性格", "场景", "开场白", "示例")

        withRegisteredTestPack(id = "t15_tabs_pack") { effectSettings ->
            compose.setContent {
                ProvideMioStyleHost(effectSettings = effectSettings, isDark = false) {
                    Column(modifier = Modifier.fillMaxWidth()) {
                        MioScrollableTabRow(
                            selectedTabIndex = selectedIndex,
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            tabTitles.forEachIndexed { idx, label ->
                                MioTab(
                                    selected = idx == selectedIndex,
                                    onClick = { selectedIndex = idx },
                                    text = { Text(label) },
                                )
                            }
                        }
                        Text("CURRENT_TAB:${tabTitles[selectedIndex]}")
                    }
                }
            }
            compose.waitForIdle()

            compose.onNodeWithText("CURRENT_TAB:人设").assertIsDisplayed()
            compose.onNodeWithText("场景").assertIsDisplayed().performClick()
            compose.waitForIdle()

            assertEquals(2, selectedIndex)
            compose.onNodeWithText("CURRENT_TAB:场景").assertIsDisplayed()
        }
    }

    @Test
    fun t15_mioWebHostScaffoldUsesIconPackAndDispatchesNavigationReloadAndCustomAction() {
        var navClicks = 0
        var reloadClicks = 0
        var extraActionClicks = 0
        val resolvedKeys = mutableSetOf<MioIconKey>()
        val spyIconPack = object : TestIconPack() {
            override fun resolve(key: MioIconKey): ImageVector {
                resolvedKeys += key
                return super.resolve(key)
            }
        }

        withRegisteredTestPack(
            id = "t15_web_host_pack",
            iconPack = spyIconPack,
        ) { effectSettings ->
            compose.setContent {
                ProvideMioStyleHost(effectSettings = effectSettings, isDark = false) {
                    MioWebHostScaffold(
                        title = "插件沙箱宿主",
                        onNavigateUp = { navClicks += 1 },
                        navigationIconKey = MioIconKey.Close,
                        navigationContentDescription = "关闭宿主",
                        onReload = { reloadClicks += 1 },
                        reloadContentDescription = "刷新宿主",
                        actions = {
                            MioTextButton(onClick = { extraActionClicks += 1 }) { Text("额外操作") }
                        },
                    ) { bodyModifier ->
                        Box(modifier = bodyModifier) {
                            Text("宿主主体内容")
                        }
                    }
                }
            }
            compose.waitForIdle()

            compose.onNodeWithText("插件沙箱宿主").assertIsDisplayed()
            compose.onNodeWithText("宿主主体内容").assertIsDisplayed()
            assertTrue("Expected MioWebHostScaffold to resolve Close via LocalMioIconPack", MioIconKey.Close in resolvedKeys)
            assertTrue("Expected MioWebHostScaffold to resolve Refresh via LocalMioIconPack", MioIconKey.Refresh in resolvedKeys)

            compose.onNodeWithContentDescription("关闭宿主").performClick()
            compose.onNodeWithContentDescription("刷新宿主").performClick()
            compose.onNodeWithText("额外操作").performClick()
            compose.waitForIdle()

            assertEquals(1, navClicks)
            assertEquals(1, reloadClicks)
            assertEquals(1, extraActionClicks)
        }
    }

    @Test
    fun t15_swipeDeleteCardForwardsActionsAndDescriptionsToCompositeRenderer() {
        var singleDeleteClicks = 0
        var dualDeleteClicks = 0
        var unmountClicks = 0
        data class SwipeCall(
            val onDelete: () -> Unit,
            val secondaryAction: SwipeCardAction?,
            val deleteDesc: String?,
            val cancelDesc: String?,
        )
        val recorded = mutableListOf<SwipeCall>()
        val spyComposite = object : TestCompositeRenderer() {
            @Composable
            override fun SwipeDeleteCard(
                onDelete: () -> Unit,
                modifier: Modifier,
                secondaryAction: SwipeCardAction?,
                deleteContentDescription: String?,
                cancelContentDescription: String?,
                content: @Composable () -> Unit,
            ) {
                recorded += SwipeCall(onDelete, secondaryAction, deleteContentDescription, cancelContentDescription)
                content()
            }
        }

        withRegisteredTestPack(
            id = "t15_swipe_card_pack",
            compositeRenderer = spyComposite,
        ) { effectSettings ->
            compose.setContent {
                ProvideMioStyleHost(effectSettings = effectSettings, isDark = false) {
                    Column(modifier = Modifier.fillMaxWidth()) {
                        SwipeDeleteCard(
                            onDelete = { singleDeleteClicks += 1 },
                            deleteContentDescription = "单动作删除",
                            cancelContentDescription = "单动作取消",
                        ) {
                            Text("单动作条目")
                        }
                        SwipeDeleteCard(
                            onDelete = { dualDeleteClicks += 1 },
                            secondaryAction = SwipeCardAction(
                                iconKey = MioIconKey.Collapse,
                                contentDescription = "取消挂载条目",
                                onClick = { unmountClicks += 1 },
                            ),
                            deleteContentDescription = "双动作删除",
                            cancelContentDescription = "双动作取消",
                        ) {
                            Text("双动作条目")
                        }
                    }
                }
            }
            compose.waitForIdle()

            assertEquals(2, recorded.size)
            assertNull(recorded[0].secondaryAction)
            assertEquals("单动作删除", recorded[0].deleteDesc)
            assertEquals("单动作取消", recorded[0].cancelDesc)
            recorded[0].onDelete()
            assertEquals(1, singleDeleteClicks)

            val secondary = requireNotNull(recorded[1].secondaryAction)
            assertEquals(MioIconKey.Collapse, secondary.iconKey)
            assertEquals("取消挂载条目", secondary.contentDescription)
            assertEquals("双动作删除", recorded[1].deleteDesc)
            assertEquals("双动作取消", recorded[1].cancelDesc)
            secondary.onClick()
            recorded[1].onDelete()
            assertEquals(1, unmountClicks)
            assertEquals(1, dualDeleteClicks)
        }
    }

    @Test
    fun t15_surfaceSemanticHelpersReturnExactSolidFillStrokeAndZeroShadowSemantics() {
        val canvasColor = Color(0xFF123456)
        val swatchColor = Color(0xFF654321)
        val borderColor = Color(0xFFABCDEF)
        val scrimColor = Color(0xCC000000)
        val trackColor = Color(0xFF224466)

        val canvas = pageCanvasSurface(canvasColor)
        assertZeroShadowSolid(canvas, canvasColor)
        assertNull(canvas.stroke)

        val plainSwatch = colorSwatchSurface(swatchColor)
        assertZeroShadowSolid(plainSwatch, swatchColor)
        assertNull(plainSwatch.stroke)

        val borderedSwatch = colorSwatchSurface(swatchColor, borderColor = borderColor, borderWidth = 2.dp)
        assertZeroShadowSolid(borderedSwatch, swatchColor)
        assertEquals(SurfaceStroke(2.dp, borderColor), borderedSwatch.stroke)

        val zeroWidthSwatch = colorSwatchSurface(swatchColor, borderColor = borderColor, borderWidth = 0.dp)
        assertZeroShadowSolid(zeroWidthSwatch, swatchColor)
        assertNull(zeroWidthSwatch.stroke)

        val scrim = mediaScrimSurface(scrimColor)
        assertZeroShadowSolid(scrim, scrimColor)
        assertNull(scrim.stroke)

        val outlined = outlinedTransparentSurface(borderColor = borderColor, borderWidth = 1.dp)
        assertZeroShadowSolid(outlined, Color.Transparent)
        assertEquals(SurfaceStroke(1.dp, borderColor), outlined.stroke)

        val zeroOutlined = outlinedTransparentSurface(borderColor = borderColor, borderWidth = 0.dp)
        assertZeroShadowSolid(zeroOutlined, Color.Transparent)
        assertNull(zeroOutlined.stroke)

        val track = dataTrackSurface(trackColor)
        assertZeroShadowSolid(track, trackColor)
        assertNull(track.stroke)
    }

    private fun assertZeroShadowSolid(style: SurfaceStyle, expectedColor: Color) {
        assertEquals(SurfaceFill.Solid(expectedColor), style.fill)
        assertEquals(0.dp, style.elevation)
        assertTrue(style.outerShadows.isEmpty())
        assertTrue(style.innerShadows.isEmpty())
        assertNull(style.rimStroke)
        assertNull(style.customModifier)
    }

    private fun isSolidBlack(c: Color): Boolean =
        c.alpha > 0.95f && c.red < 0.05f && c.green < 0.05f && c.blue < 0.05f
}

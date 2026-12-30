package com.mine.mio.core.designsystem.component

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.input.OutputTransformation
import androidx.compose.foundation.text.input.TextFieldLineLimits
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.material3.DatePickerColors
import androidx.compose.material3.DatePickerState
import androidx.compose.material3.DrawerState
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FabPosition
import androidx.compose.material3.IconButtonColors
import androidx.compose.material3.ListItemColors
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.MenuItemColors
import androidx.compose.material3.SwipeToDismissBoxState
import androidx.compose.material3.TabIndicatorScope
import androidx.compose.material3.Text
import androidx.compose.material3.TextFieldColors
import androidx.compose.material3.TimePickerColors
import androidx.compose.material3.TimePickerState
import androidx.compose.material3.TopAppBarColors
import androidx.compose.material3.TopAppBarScrollBehavior
import androidx.compose.material3.rememberDatePickerState
import androidx.compose.material3.rememberTimePickerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.DpOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.width
import androidx.compose.ui.window.PopupProperties
import com.mine.mio.core.designsystem.motion.LocalReducedMotion
import com.mine.mio.core.designsystem.theme.MioTheme
import com.mine.mio.core.designsystem.theme.style.ColorSpec
import com.mine.mio.core.designsystem.theme.style.CompiledSurfacePack
import com.mine.mio.core.designsystem.theme.style.DefaultControlRenderer
import com.mine.mio.core.designsystem.theme.style.DelegatingPageChromeRenderer
import com.mine.mio.core.designsystem.theme.style.DesignSystemTestFixtures
import com.mine.mio.core.designsystem.theme.style.FillSpec
import com.mine.mio.core.designsystem.theme.style.FloatingPageChromeRenderer
import com.mine.mio.core.designsystem.theme.style.LocalMioStyleKit
import com.mine.mio.core.designsystem.theme.style.LocalSurfaceEngine
import com.mine.mio.core.designsystem.theme.style.MioControlRenderer
import com.mine.mio.core.designsystem.theme.style.MioPageChromeRenderer
import com.mine.mio.core.designsystem.theme.style.SchemeColorSlot
import com.mine.mio.core.designsystem.theme.style.SurfaceSlot
import com.mine.mio.core.designsystem.theme.style.SurfaceSpec
import com.mine.mio.core.designsystem.theme.style.SurfaceStyle
import com.mine.mio.core.designsystem.theme.styleColors
import com.mine.mio.core.designsystem.theme.textColors
import dev.chrisbanes.haze.HazeState
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * T06 RED 契约测试：暴露当前 `designsystem` 在控制渲染器色彩语义、选卡槽位消费、
 * `LocalReducedMotion` 色板直切与 B 类薄壳组件插槽委托上的真实缺陷。
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class DesignSystemSocketDelegationTest {

    @get:Rule
    val compose = createComposeRule()

    @Before
    fun setUp() {
        DesignSystemTestFixtures.install()
    }

    @After
    fun tearDown() {
        DesignSystemTestFixtures.reset()
    }

    @Test
    fun filledIconButtonSeparatesEnabledAndActiveContentColorSemantics() {
        var disabledTextColor: Color? = null
        var onPrimaryColor: Color? = null
        var enabledInactiveContentColor: Color? = null
        var disabledActiveContentColor: Color? = null

        compose.setContent {
            MioTheme(styleKit = DesignSystemTestFixtures.fakeClassicPack) {
                disabledTextColor = MaterialTheme.textColors.disabled
                onPrimaryColor = MaterialTheme.styleColors.colorScheme.onPrimary
                MioFilledIconButton(onClick = {}, enabled = true, active = false) {
                    enabledInactiveContentColor = LocalContentColor.current
                }
                MioFilledIconButton(onClick = {}, enabled = false, active = true) {
                    disabledActiveContentColor = LocalContentColor.current
                }
            }
        }
        compose.waitForIdle()

        val resolvedDisabledText = requireNotNull(disabledTextColor)
        val resolvedOnPrimary = requireNotNull(onPrimaryColor)
        val resolvedEnabledInactive = requireNotNull(enabledInactiveContentColor)
        val resolvedDisabledActive = requireNotNull(disabledActiveContentColor)

        assertNotEquals(
            "可点击未激活态 (enabled=true, active=false) 内容色不得等于禁用态低对比度 textColors.disabled",
            resolvedDisabledText,
            resolvedEnabledInactive,
        )
        assertNotEquals(
            "禁用态 (enabled=false, active=true) 内容色不得保持全亮激活态 colorScheme.onPrimary",
            resolvedOnPrimary,
            resolvedDisabledActive,
        )
    }

    @Test
    fun defaultControlRendererSelectedEntityCardStyleConsumesCardSelectedSlot() {
        val testPack = DesignSystemTestFixtures.fakeClassicPack.copy(
            id = "test_card_selected_slot_pack",
            controlRenderer = object : DefaultControlRenderer() {},
            surfaceCompiler = { _, _, _, _ ->
                val pack = DesignSystemTestFixtures.fakeFlatSurfacePack { slot ->
                    if (slot == SurfaceSlot.CardSelected) {
                        SurfaceSpec(fill = FillSpec.Solid(ColorSpec.Absolute(0xFFFF1744)))
                    } else {
                        SurfaceSpec(fill = FillSpec.Solid(ColorSpec.Scheme(SchemeColorSlot.SurfaceContainer)))
                    }
                }
                CompiledSurfacePack(
                    glassAllowedSlots = pack,
                    opaqueFallbackSlots = pack,
                    semantics = DesignSystemTestFixtures.fakeSemantics(supportsGlass = false),
                )
            },
        )

        var renderedStyle: SurfaceStyle? = null
        var expectedStyle: SurfaceStyle? = null

        compose.setContent {
            MioTheme(styleKit = testPack) {
                renderedStyle = LocalMioStyleKit.current.controlRenderer.selectedEntityCardStyle()
                expectedStyle = LocalSurfaceEngine.current.surface(SurfaceSlot.CardSelected, null)
            }
        }
        compose.waitForIdle()

        assertNotNull(renderedStyle)
        assertNotNull(expectedStyle)
        assertEquals(
            "DefaultControlRenderer.selectedEntityCardStyle() 必须消费 SurfaceSlot.CardSelected 的 fill",
            expectedStyle!!.fill,
            renderedStyle!!.fill,
        )
    }

    @Test
    fun mioThemeSkipsColorSchemeTransitionAnimationOnFirstFrameWhenReducedMotionIsTrue() {
        var darkTheme by mutableStateOf(false)
        var observedBackground: Color? = null
        val expectedLightBackground = DesignSystemTestFixtures.fakeBaseColorInput(isDark = false).scheme.background
        val expectedDarkBackground = DesignSystemTestFixtures.fakeBaseColorInput(isDark = true).scheme.background

        compose.mainClock.autoAdvance = false
        try {
            compose.setContent {
                CompositionLocalProvider(LocalReducedMotion provides true) {
                    MioTheme(darkTheme = darkTheme) {
                        observedBackground = MaterialTheme.styleColors.colorScheme.background
                    }
                }
            }
            compose.runOnUiThread { Snapshot.sendApplyNotifications() }
            compose.mainClock.advanceTimeByFrame()
            compose.waitForIdle()
            assertEquals(expectedLightBackground, observedBackground)

            compose.runOnIdle { darkTheme = true }
            compose.runOnUiThread { Snapshot.sendApplyNotifications() }
            compose.mainClock.advanceTimeByFrame()
            compose.waitForIdle()

            assertEquals(
                "LocalReducedMotion=true 时切换 darkTheme 后第 1 帧应立即到达暗色目标背景色（零插值残影）",
                expectedDarkBackground,
                observedBackground,
            )
        } finally {
            compose.mainClock.autoAdvance = true
        }
    }

    @Test
    fun controlRendererDeclaresAllThinComponentSockets() {
        val declaredMethods = MioControlRenderer::class.java.declaredMethods
            .filterNot { it.isSynthetic || it.name.endsWith("\$default") }
            .map { it.name }

        val expectedSockets = listOf(
            "FilledTonalIconButton",
            "OutlinedIconButton",
            "ListItem",
            "DropdownMenu",
            "DropdownMenuItem",
            "ScrollableTabRow",
            "Tab",
            "OutlinedTextField",
            "ExposedDropdownField",
            "DatePicker",
            "TimePicker",
            "SwipeToDismissBox",
        )

        val missing = expectedSockets.filter { expected ->
            declaredMethods.none { name -> name == expected || name.startsWith("$expected-") }
        }
        assertTrue(
            "MioControlRenderer 缺少以下插槽声明: $missing（当前已声明: $declaredMethods）",
            missing.isEmpty(),
        )
    }

    @Test
    fun pageChromeRendererDeclaresAllScaffoldAndAppBarSockets() {
        val declaredMethods = MioPageChromeRenderer::class.java.declaredMethods
            .filterNot { it.isSynthetic || it.name.endsWith("\$default") }
            .map { it.name }

        val expectedSockets = listOf(
            "Scaffold",
            "ModalNavigationDrawer",
            "TopAppBar",
        )

        val missing = expectedSockets.filter { expected ->
            declaredMethods.none { name -> name == expected || name.startsWith("$expected-") }
        }
        assertTrue(
            "MioPageChromeRenderer 缺少以下插槽声明: $missing（当前已声明: $declaredMethods）",
            missing.isEmpty(),
        )
    }

    @OptIn(ExperimentalMaterial3Api::class)
    @Test
    fun thinComponentsDelegateToControlAndPageChromeRendererSocketsAtRuntime() {
        val hitControlSockets = linkedSetOf<String>()
        val hitChromeSockets = linkedSetOf<String>()

        val spyControlRenderer = object : DefaultControlRenderer() {
            @Composable
            override fun FilledTonalIconButton(
                onClick: () -> Unit, modifier: Modifier, enabled: Boolean, shape: Shape?,
                colors: IconButtonColors?, interactionSource: MutableInteractionSource?, content: @Composable () -> Unit,
            ) {
                hitControlSockets += "FilledTonalIconButton"
                super.FilledTonalIconButton(onClick, modifier, enabled, shape, colors, interactionSource, content)
            }

            @Composable
            override fun OutlinedIconButton(
                onClick: () -> Unit, modifier: Modifier, enabled: Boolean, shape: Shape?,
                colors: IconButtonColors?, border: BorderStroke?, interactionSource: MutableInteractionSource?, content: @Composable () -> Unit,
            ) {
                hitControlSockets += "OutlinedIconButton"
                super.OutlinedIconButton(onClick, modifier, enabled, shape, colors, border, interactionSource, content)
            }

            @Composable
            override fun ListItem(
                headlineContent: @Composable () -> Unit, modifier: Modifier, overlineContent: (@Composable () -> Unit)?,
                supportingContent: (@Composable () -> Unit)?, leadingContent: (@Composable () -> Unit)?,
                trailingContent: (@Composable () -> Unit)?, colors: ListItemColors?, tonalElevation: Dp, shadowElevation: Dp,
            ) {
                hitControlSockets += "ListItem"
                super.ListItem(
                    headlineContent, modifier, overlineContent, supportingContent, leadingContent, trailingContent, colors, tonalElevation, shadowElevation,
                )
            }

            @Composable
            override fun DropdownMenu(
                expanded: Boolean, onDismissRequest: () -> Unit, modifier: Modifier, offset: DpOffset,
                scrollState: ScrollState?, shape: Shape?, surfaceSlot: SurfaceSlot, hazeState: HazeState?,
                properties: PopupProperties?, content: @Composable ColumnScope.() -> Unit,
            ) {
                hitControlSockets += "DropdownMenu"
                super.DropdownMenu(expanded, onDismissRequest, modifier, offset, scrollState, shape, surfaceSlot, hazeState, properties, content)
            }

            @Composable
            override fun DropdownMenuItem(
                text: @Composable () -> Unit, onClick: () -> Unit, modifier: Modifier,
                leadingIcon: (@Composable () -> Unit)?, trailingIcon: (@Composable () -> Unit)?,
                enabled: Boolean, colors: MenuItemColors?, contentPadding: PaddingValues, interactionSource: MutableInteractionSource?,
            ) {
                hitControlSockets += "DropdownMenuItem"
                super.DropdownMenuItem(text, onClick, modifier, leadingIcon, trailingIcon, enabled, colors, contentPadding, interactionSource)
            }

            @Composable
            override fun ScrollableTabRow(
                selectedTabIndex: Int, modifier: Modifier, scrollState: ScrollState?, containerColor: Color,
                contentColor: Color, edgePadding: Dp, indicator: (@Composable TabIndicatorScope.() -> Unit)?,
                divider: (@Composable () -> Unit)?, tabs: @Composable () -> Unit,
            ) {
                hitControlSockets += "ScrollableTabRow"
                super.ScrollableTabRow(selectedTabIndex, modifier, scrollState, containerColor, contentColor, edgePadding, indicator, divider, tabs)
            }

            @Composable
            override fun Tab(
                selected: Boolean, onClick: () -> Unit, modifier: Modifier, enabled: Boolean, shape: Shape?,
                text: (@Composable () -> Unit)?, icon: (@Composable () -> Unit)?,
                selectedContentColor: Color, unselectedContentColor: Color, interactionSource: MutableInteractionSource?,
            ) {
                hitControlSockets += "Tab"
                super.Tab(selected, onClick, modifier, enabled, shape, text, icon, selectedContentColor, unselectedContentColor, interactionSource)
            }

            @Composable
            override fun OutlinedTextField(
                state: TextFieldState, modifier: Modifier, enabled: Boolean, readOnly: Boolean, textStyle: TextStyle?,
                label: (@Composable () -> Unit)?, placeholder: (@Composable () -> Unit)?, trailingIcon: (@Composable () -> Unit)?,
                supportingText: (@Composable () -> Unit)?, isError: Boolean, outputTransformation: OutputTransformation?,
                keyboardOptions: KeyboardOptions, lineLimits: TextFieldLineLimits, scrollState: ScrollState?,
                shape: Shape?, colors: TextFieldColors?,
            ) {
                hitControlSockets += "OutlinedTextField"
                super.OutlinedTextField(
                    state, modifier, enabled, readOnly, textStyle, label, placeholder, trailingIcon, supportingText,
                    isError, outputTransformation, keyboardOptions, lineLimits, scrollState, shape, colors,
                )
            }

            @Composable
            override fun ExposedDropdownField(
                label: String, valueKey: String, options: List<Pair<String, String>>,
                onValueChange: (String) -> Unit, modifier: Modifier, enabled: Boolean,
            ) {
                hitControlSockets += "ExposedDropdownField"
                super.ExposedDropdownField(label, valueKey, options, onValueChange, modifier, enabled)
            }

            @Composable
            override fun DatePicker(state: DatePickerState, modifier: Modifier, colors: DatePickerColors?) {
                hitControlSockets += "DatePicker"
                super.DatePicker(state, modifier, colors)
            }

            @Composable
            override fun TimePicker(state: TimePickerState, modifier: Modifier, colors: TimePickerColors?) {
                hitControlSockets += "TimePicker"
                super.TimePicker(state, modifier, colors)
            }

            @Composable
            override fun SwipeToDismissBox(
                state: SwipeToDismissBoxState, backgroundContent: @Composable RowScope.() -> Unit, modifier: Modifier,
                enableDismissFromStartToEnd: Boolean, enableDismissFromEndToStart: Boolean, gesturesEnabled: Boolean,
                content: @Composable RowScope.() -> Unit,
            ) {
                hitControlSockets += "SwipeToDismissBox"
                super.SwipeToDismissBox(
                    state, backgroundContent, modifier, enableDismissFromStartToEnd, enableDismissFromEndToStart, gesturesEnabled, content,
                )
            }
        }

        val spyChromeRenderer = object : DelegatingPageChromeRenderer(FloatingPageChromeRenderer) {
            @Composable
            override fun Scaffold(
                modifier: Modifier, topBar: @Composable () -> Unit, bottomBar: @Composable () -> Unit,
                snackbarHost: @Composable () -> Unit, floatingActionButton: @Composable () -> Unit,
                floatingActionButtonPosition: FabPosition, containerColor: Color, contentColor: Color,
                contentWindowInsets: WindowInsets?, content: @Composable (PaddingValues) -> Unit,
            ) {
                hitChromeSockets += "Scaffold"
                super.Scaffold(
                    modifier, topBar, bottomBar, snackbarHost, floatingActionButton,
                    floatingActionButtonPosition, containerColor, contentColor, contentWindowInsets, content,
                )
            }

            @Composable
            override fun ModalNavigationDrawer(
                drawerContent: @Composable () -> Unit, modifier: Modifier, drawerState: DrawerState?,
                gesturesEnabled: Boolean, scrimColor: Color, content: @Composable () -> Unit,
            ) {
                hitChromeSockets += "ModalNavigationDrawer"
                super.ModalNavigationDrawer(drawerContent, modifier, drawerState, gesturesEnabled, scrimColor, content)
            }

            @Composable
            override fun TopAppBar(
                title: @Composable () -> Unit, modifier: Modifier, navigationIcon: @Composable () -> Unit,
                actions: @Composable RowScope.() -> Unit, expandedHeight: Dp, windowInsets: WindowInsets?,
                colors: TopAppBarColors?, scrollBehavior: TopAppBarScrollBehavior?,
            ) {
                hitChromeSockets += "TopAppBar"
                super.TopAppBar(title, modifier, navigationIcon, actions, expandedHeight, windowInsets, colors, scrollBehavior)
            }
        }

        val spyPack = DesignSystemTestFixtures.fakeClassicPack.copy(
            id = "test_spy_socket_pack",
            controlRenderer = spyControlRenderer,
            chromeRenderer = spyChromeRenderer,
        )

        compose.setContent {
            MioTheme(styleKit = spyPack) {
                val dateState = rememberDatePickerState(initialSelectedDateMillis = 1_700_000_000_000L)
                val timeState = rememberTimePickerState(initialHour = 10, initialMinute = 0, is24Hour = true)
                Box(modifier = Modifier.size(400.dp, 800.dp)) {
                    MioModalNavigationDrawer(drawerContent = { Text("Drawer") }) {
                        MioWebHostScaffold(title = "Host", onNavigateUp = {}) { bodyMod ->
                            Box(modifier = bodyMod) {
                                MioScaffold {
                                    Column {
                                        MioFilledTonalIconButton(onClick = {}) { Text("T") }
                                        MioOutlinedIconButton(onClick = {}) { Text("O") }
                                        MioScrollableTabRow(selectedTabIndex = 0) {
                                            MioTab(selected = true, onClick = {}, text = { Text("Tab1") })
                                        }
                                        CardGroup {
                                            item(onClick = {}) { Text("Row1") }
                                        }
                                        EditorTextField(label = "Name", value = "Alice", onValueChange = {})
                                        EditorDropdownField(
                                            label = "Role",
                                            valueKey = "a",
                                            options = listOf("a" to "Admin"),
                                            onValueChange = {},
                                        )
                                        SwipeDeleteCard(onDelete = {}) { Text("Swipe") }
                                        AppPopover(expanded = true, onDismiss = {}) {
                                            Box(Modifier.size(1.dp))
                                            MioDropdownMenu(expanded = true, onDismissRequest = {}) {
                                                MioDropdownMenuItem(text = { Text("Menu1") }, onClick = {})
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }
                    MioDatePickerDialog(state = dateState, onDismissRequest = {}, onConfirm = {})
                    MioTimePickerDialog(state = timeState, onDismissRequest = {}, onConfirm = { _, _ -> })
                }
            }
        }
        compose.waitForIdle()

        val expectedControlHits = setOf(
            "FilledTonalIconButton",
            "OutlinedIconButton",
            "ListItem",
            "DropdownMenu",
            "DropdownMenuItem",
            "ScrollableTabRow",
            "Tab",
            "OutlinedTextField",
            "ExposedDropdownField",
            "DatePicker",
            "TimePicker",
            "SwipeToDismissBox",
        )
        val expectedChromeHits = setOf(
            "Scaffold",
            "ModalNavigationDrawer",
            "TopAppBar",
        )
        assertTrue(
            "以下 MioControlRenderer 插槽未在运行时命中: ${expectedControlHits - hitControlSockets} (已命中: $hitControlSockets)",
            hitControlSockets.containsAll(expectedControlHits),
        )
        assertTrue(
            "以下 MioPageChromeRenderer 插槽未在运行时命中: ${expectedChromeHits - hitChromeSockets} (已命中: $hitChromeSockets)",
            hitChromeSockets.containsAll(expectedChromeHits),
        )
    }

    @Test
    @Config(sdk = [36], qualifiers = "w412dp-h800dp-xhdpi")
    fun segmentedChoiceRowFullWidthFalseDelegatesAndMeasuresCompactly() {
        val capturedFullWidth = mutableListOf<Boolean>()
        val spyRenderer = object : DefaultControlRenderer() {
            @Composable
            override fun <T> SingleChoiceSegmented(
                options: List<T>,
                selected: T?,
                onSelect: (T) -> Unit,
                modifier: Modifier,
                fullWidth: Boolean,
                selectable: (T) -> Boolean,
                label: @Composable (T) -> String,
            ) {
                capturedFullWidth += fullWidth
                super.SingleChoiceSegmented(options, selected, onSelect, modifier, fullWidth, selectable, label)
            }
        }
        val spyPack = DesignSystemTestFixtures.fakeClassicPack.copy(
            id = "test_segmented_fullwidth_pack",
            controlRenderer = spyRenderer,
        )

        compose.setContent {
            MioTheme(styleKit = spyPack) {
                Column(modifier = Modifier.width(360.dp)) {
                    SegmentedChoiceRow(
                        options = listOf("A", "B"),
                        selected = "A",
                        onSelect = {},
                        modifier = Modifier.testTag("compact_segmented"),
                        fullWidth = false,
                        label = { it },
                    )
                    SegmentedChoiceRow(
                        options = listOf("A", "B"),
                        selected = "A",
                        onSelect = {},
                        modifier = Modifier.testTag("full_segmented"),
                        fullWidth = true,
                        label = { it },
                    )
                }
            }
        }
        compose.waitForIdle()

        assertEquals(listOf(false, true), capturedFullWidth)
        val compactBounds = compose.onNodeWithTag("compact_segmented").getUnclippedBoundsInRoot()
        val fullBounds = compose.onNodeWithTag("full_segmented").getUnclippedBoundsInRoot()
        assertTrue(
            "fullWidth=false 必须紧凑自适应宽度且显著窄于 fullWidth=true (compact=${compactBounds.width}, full=${fullBounds.width})",
            compactBounds.width < fullBounds.width && compactBounds.width < 280.dp && fullBounds.width >= 350.dp,
        )
    }

    @Test
    fun mioScaffoldDefaultContainerColorMatchesPageCanvasColor() {
        var capturedScaffoldContainer: Color? = null
        var expectedCanvas: Color? = null
        var backgroundToken: Color? = null

        val spyChrome = object : DelegatingPageChromeRenderer(FloatingPageChromeRenderer) {
            @Composable
            override fun Scaffold(
                modifier: Modifier,
                topBar: @Composable () -> Unit,
                bottomBar: @Composable () -> Unit,
                snackbarHost: @Composable () -> Unit,
                floatingActionButton: @Composable () -> Unit,
                floatingActionButtonPosition: FabPosition,
                containerColor: Color,
                contentColor: Color,
                contentWindowInsets: WindowInsets?,
                content: @Composable (PaddingValues) -> Unit,
            ) {
                capturedScaffoldContainer = containerColor
                super.Scaffold(
                    modifier, topBar, bottomBar, snackbarHost, floatingActionButton,
                    floatingActionButtonPosition, containerColor, contentColor, contentWindowInsets, content,
                )
            }
        }
        val testPack = DesignSystemTestFixtures.fakeClassicPack.copy(
            id = "test_scaffold_canvas_pack",
            chromeRenderer = spyChrome,
        )

        compose.setContent {
            MioTheme(styleKit = testPack, darkTheme = true) {
                expectedCanvas = LocalSurfaceEngine.current.pageCanvasColor()
                backgroundToken = MaterialTheme.styleColors.colorScheme.background
                MioScaffold {
                    Box(modifier = Modifier.size(1.dp))
                }
            }
        }
        compose.waitForIdle()

        assertNotNull(expectedCanvas)
        assertNotNull(capturedScaffoldContainer)
        assertNotEquals("Precondition: pageCanvasColor differs from colorScheme.background", backgroundToken, expectedCanvas)
        assertEquals(
            "MioScaffold 默认 containerColor 必须对齐 LocalSurfaceEngine.current.pageCanvasColor()",
            expectedCanvas,
            capturedScaffoldContainer,
        )
    }
}

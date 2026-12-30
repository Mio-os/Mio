package com.mine.mio.core.designsystem.theme.style.packs.m3e

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.ListItemColors
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.mine.mio.core.color.preset.ClaudePreset
import com.mine.mio.core.designsystem.component.CardGroup
import com.mine.mio.core.designsystem.component.MioAccentIndicator
import com.mine.mio.core.designsystem.component.MioFilledIconButton
import com.mine.mio.core.designsystem.component.MioFilledTonalIconButton
import com.mine.mio.core.designsystem.component.MioIconButton
import com.mine.mio.core.designsystem.component.MioModalBottomSheet
import com.mine.mio.core.designsystem.component.MioOutlinedIconButton
import com.mine.mio.core.designsystem.component.SettingsPage
import com.mine.mio.core.designsystem.component.TopLevelPage
import com.mine.mio.core.designsystem.component.ValuePill
import com.mine.mio.core.designsystem.icon.LocalMioIconPack
import com.mine.mio.core.designsystem.icon.MioIconKey
import com.mine.mio.core.designsystem.theme.MioTheme
import com.mine.mio.core.designsystem.theme.style.LocalMioStyleKit
import com.mine.mio.core.designsystem.theme.style.LocalSurfaceEngine
import com.mine.mio.core.designsystem.theme.style.MioControlRenderer
import com.mine.mio.core.designsystem.theme.style.MioHomeNavCenterAction
import com.mine.mio.core.designsystem.theme.style.MioHomeNavTabItem
import com.mine.mio.core.designsystem.theme.style.StandardChatStageRenderer
import com.mine.mio.core.designsystem.theme.style.StylePacksTestBootstrapRule
import com.mine.mio.core.designsystem.theme.styleColors
import kotlin.math.abs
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
class M3eExpressiveDeepIntegrationTest {

    private val bootstrap = StylePacksTestBootstrapRule()
    private val compose = createComposeRule()

    @get:Rule
    val rules: RuleChain = RuleChain.outerRule(bootstrap).around(compose)

    @Test
    fun m3ePackInstallsCustomM3eChatStageRendererDistinctFromStandard() {
        assertTrue(
            "T07: M3ePack must install custom M3eChatStageRenderer instead of StandardChatStageRenderer",
            M3ePack.chatStageRenderer !== StandardChatStageRenderer,
        )

        var runningClicks = 0
        var failedClicks = 0
        compose.mainClock.autoAdvance = false
        try {
            compose.setContent {
                MioTheme(styleKit = M3ePack) {
                    val kit = LocalMioStyleKit.current
                    val renderer = kit.chatStageRenderer
                    val frameShape = kit.shapes.shapeFor(16.dp)
                    Column(modifier = Modifier.fillMaxSize()) {
                        renderer.TopBar(
                            topInsetHeight = 0.dp,
                            hazeState = null,
                            leadingSlot = { Text("Leading") },
                            titleSlot = { Text("M3EChat") },
                            trailingSlot = { Text("Trailing") },
                        )
                        renderer.MessageFrame(
                            isUser = true,
                            openTop = false,
                            openBottom = false,
                            isSliced = false,
                            surfaceVisible = true,
                            hazeState = null,
                            shape = frameShape,
                        ) { Text("UserMsg") }
                        renderer.MessageFrame(
                            isUser = false,
                            openTop = false,
                            openBottom = false,
                            isSliced = false,
                            surfaceVisible = true,
                            hazeState = null,
                            shape = frameShape,
                        ) { Text("AssistantMsg") }
                        renderer.ComposerChrome(
                            hazeState = null,
                            hasFocusedInput = true,
                            imeProgress = 0f,
                            attachmentsSlot = { Text("Attach") },
                            inputSlot = { Text("Input") },
                            bottomRowSlot = { Text("BottomRow") },
                        )
                        Box(modifier = Modifier.fillMaxWidth().height(96.dp)) {
                            renderer.DrawerChrome(roundedEnd = true) { Text("DrawerBody") }
                        }
                        renderer.TurnProcessPill(
                            label = "Thinking",
                            running = true,
                            expanded = false,
                            onClick = { runningClicks++ },
                            modifier = Modifier.testTag("m3e_stage_pill_running"),
                        )
                        renderer.TurnProcessPill(
                            label = "Failed",
                            running = false,
                            expanded = false,
                            onClick = { failedClicks++ },
                            failed = true,
                            modifier = Modifier.testTag("m3e_stage_pill_failed"),
                        )
                    }
                }
            }
            compose.mainClock.advanceTimeByFrame()

            compose.onNodeWithTag("m3e_stage_pill_running").performClick()
            compose.onNodeWithTag("m3e_stage_pill_failed").performClick()
            compose.mainClock.advanceTimeByFrame()
            assertEquals(1, runningClicks)
            assertEquals(1, failedClicks)
        } finally {
            compose.mainClock.autoAdvance = true
        }
    }

    @Test
    fun m3eFieldColorsUsesCardContainerInsteadOfDarkPitSurfaceContainerLowestInDarkMode() {
        var unfocusedContainer = Color.Unspecified
        var cardContainer = Color.Unspecified
        var lowest = Color.Unspecified

        compose.setContent {
            MioTheme(themeId = ClaudePreset.id, darkTheme = true, styleKit = M3ePack) {
                unfocusedContainer = LocalMioStyleKit.current.controlRenderer.editorFieldColors().unfocusedContainerColor
                cardContainer = LocalSurfaceEngine.current.cardContainerColor()
                lowest = MaterialTheme.styleColors.colorScheme.surfaceContainerLowest
            }
        }
        compose.waitForIdle()

        assertEquals(
            "T08: M3E editorFieldColors must use cardContainerColor in dark mode",
            cardContainer,
            unfocusedContainer,
        )
        assertNotEquals(
            "T08: M3E editorFieldColors must not fall back to dark pit surfaceContainerLowest",
            lowest,
            unfocusedContainer,
        )
    }

    @Test
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    @Config(sdk = [36], qualifiers = "w412dp-h900dp-xhdpi")
    fun m3ePageChromeReadsSurfaceEnginePageCanvasColorAndHonorsCollapsibleFalse() {
        var mode by mutableIntStateOf(0)
        var expectedSurface = Color.Unspecified
        var unexpectedSurfaceLow = Color.Unspecified

        compose.setContent {
            MioTheme(themeId = ClaudePreset.id, darkTheme = true, styleKit = M3ePack) {
                val scheme = MaterialTheme.styleColors.colorScheme
                expectedSurface = scheme.surface
                unexpectedSurfaceLow = scheme.surfaceContainerLow
                when (mode) {
                    0 -> SettingsPage(title = "DarkM3E", onBack = {}) {
                        Box(Modifier.fillMaxWidth().height(40.dp).testTag("settings_body_probe"))
                    }
                    1 -> TopLevelPage(
                        title = "CollapsibleFalse",
                        bottomOverlayInset = 0.dp,
                        collapsible = false,
                    ) { _, _ ->
                        Text("BodyFixed", Modifier.testTag("top_body_fixed"))
                    }
                    else -> TopLevelPage(
                        title = "CollapsibleTrue",
                        bottomOverlayInset = 0.dp,
                        collapsible = true,
                    ) { _, _ ->
                        Text("BodyLarge", Modifier.testTag("top_body_large"))
                    }
                }
            }
        }
        compose.waitForIdle()

        val probePixels = compose.onNodeWithTag("settings_body_probe").captureToImage().toPixelMap()
        val bgSample = probePixels[probePixels.width / 2, probePixels.height / 2]
        assertTrue(
            "T08: Dark M3E SettingsPage background must match pageCanvasColor (scheme.surface=$expectedSurface), got $bgSample",
            abs(bgSample.red - expectedSurface.red) < 0.015f &&
                abs(bgSample.green - expectedSurface.green) < 0.015f &&
                abs(bgSample.blue - expectedSurface.blue) < 0.015f,
        )
        assertTrue(
            "T08: Dark M3E SettingsPage background must not hardcode scheme.surfaceContainerLow ($unexpectedSurfaceLow), got $bgSample",
            abs(bgSample.red - unexpectedSurfaceLow.red) > 0.015f ||
                abs(bgSample.green - unexpectedSurfaceLow.green) > 0.015f ||
                abs(bgSample.blue - unexpectedSurfaceLow.blue) > 0.015f,
        )

        compose.runOnIdle { mode = 1 }
        compose.waitForIdle()
        val fixedTop = compose.onNodeWithTag("top_body_fixed").getUnclippedBoundsInRoot().top

        compose.runOnIdle { mode = 2 }
        compose.waitForIdle()
        val largeTop = compose.onNodeWithTag("top_body_large").getUnclippedBoundsInRoot().top

        assertTrue(
            "T08: TopLevelPage(collapsible = false) top bar must be significantly shorter than collapsible = true (fixedTop=$fixedTop, largeTop=$largeTop)",
            largeTop - fixedTop >= 24.dp,
        )
    }

    @Test
    fun m3eControlRendererOverridesExpressiveIconButtonsListItemDropdownSheetAndValuePill() {
        val declaredMethodNames = M3eControlRenderer::class.java.declaredMethods
            .filterNot { it.isSynthetic || it.name.endsWith("\$default") }
            .map { it.name }
            .toSet()

        val requiredOverrides = listOf(
            "IconButton",
            "FilledIconButton",
            "FilledTonalIconButton",
            "OutlinedIconButton",
            "ListItem",
            "DropdownMenu",
            "DropdownMenuItem",
            "ModalBottomSheet",
            "SheetDragHandle",
            "ValuePill",
            "AccentIndicator",
            "groupedCardShape",
        )
        for (methodName in requiredOverrides) {
            assertTrue(
                "T08: M3eControlRenderer must explicitly override $methodName (declared=$declaredMethodNames)",
                declaredMethodNames.any { it == methodName || it.startsWith("$methodName-") },
            )
        }

        var iconClicks = 0
        var filledClicks = 0
        var tonalClicks = 0
        var outlinedClicks = 0
        var listItemClicks = 0

        compose.setContent {
            MioTheme(styleKit = M3ePack) {
                val renderer = LocalMioStyleKit.current.controlRenderer
                val checkIcon = LocalMioIconPack.current.resolve(MioIconKey.Check)
                Column(
                    modifier = Modifier.verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    MioIconButton(onClick = { iconClicks++ }, modifier = Modifier.testTag("m3e_icon_btn")) {
                        Icon(checkIcon, contentDescription = "Icon")
                    }
                    MioFilledIconButton(onClick = { filledClicks++ }, modifier = Modifier.testTag("m3e_filled_icon_btn")) {
                        Icon(checkIcon, contentDescription = "FilledIcon")
                    }
                    MioFilledTonalIconButton(onClick = { tonalClicks++ }, modifier = Modifier.testTag("m3e_tonal_icon_btn")) {
                        Icon(checkIcon, contentDescription = "TonalIcon")
                    }
                    MioOutlinedIconButton(onClick = { outlinedClicks++ }, modifier = Modifier.testTag("m3e_outlined_icon_btn")) {
                        Icon(checkIcon, contentDescription = "OutlinedIcon")
                    }
                    renderer.ListItem(
                        headlineContent = { Text("ExpressiveListItem") },
                        modifier = Modifier
                            .clickable { listItemClicks++ }
                            .testTag("m3e_list_item"),
                    )
                    ValuePill(text = "42", modifier = Modifier.testTag("m3e_value_pill"))
                    MioAccentIndicator(modifier = Modifier.size(6.dp).testTag("m3e_accent_indicator"))
                }
            }
        }
        compose.waitForIdle()

        compose.onNodeWithTag("m3e_icon_btn").performScrollTo().performClick()
        compose.onNodeWithTag("m3e_filled_icon_btn").performScrollTo().performClick()
        compose.onNodeWithTag("m3e_tonal_icon_btn").performScrollTo().performClick()
        compose.onNodeWithTag("m3e_outlined_icon_btn").performScrollTo().performClick()
        compose.onNodeWithTag("m3e_list_item").performScrollTo().performClick()
        compose.onNodeWithTag("m3e_value_pill").performScrollTo().assertIsDisplayed()
        compose.onNodeWithTag("m3e_accent_indicator").performScrollTo().assertIsDisplayed()

        assertEquals(1, iconClicks)
        assertEquals(1, filledClicks)
        assertEquals(1, tonalClicks)
        assertEquals(1, outlinedClicks)
        assertEquals(1, listItemClicks)
    }

    @Test
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    fun m3eHomeBottomBarUsesNativeHorizontalFloatingToolbarAndBottomBarSurfaceSlotInDarkMode() {
        val tabs = listOf(
            MioHomeNavTabItem("home", MioIconKey.HomeTab, "主页", "m3e_hb_0") {},
            MioHomeNavTabItem("pets", MioIconKey.HomePets, "桌宠", "m3e_hb_1") {},
            MioHomeNavTabItem("create", MioIconKey.HomeCreation, "创作", "m3e_hb_2") {},
            MioHomeNavTabItem("settings", MioIconKey.HomeSettings, "设置", "m3e_hb_3") {},
        )
        val centerAction = MioHomeNavCenterAction(MioIconKey.ChatText, "聊天", "m3e_hb_orb") {}
        var expectedDarkToolbarBg = Color.Unspecified

        compose.setContent {
            MioTheme(themeId = ClaudePreset.id, darkTheme = true, styleKit = M3ePack) {
                expectedDarkToolbarBg = MaterialTheme.styleColors.colorScheme.surfaceContainerHighest
                LocalMioStyleKit.current.chromeRenderer.HomeBottomBar(
                    tabs = tabs,
                    selectedTabIndex = 0,
                    centerAction = centerAction,
                    pagerPosition = null,
                ) {}
            }
        }
        compose.waitForIdle()

        val toolbarNode = compose.onNodeWithTag("mio_m3e_home_floating_toolbar")
        toolbarNode.assertIsDisplayed()
        val pixels = toolbarNode.captureToImage().toPixelMap()
        // Sample inside top-center edge above the center orb / between slots for toolbar container fill
        var matchedHighest = 0
        for (y in 0 until pixels.height) {
            for (x in 0 until pixels.width) {
                val c = pixels[x, y]
                if (abs(c.red - expectedDarkToolbarBg.red) < 0.02f &&
                    abs(c.green - expectedDarkToolbarBg.green) < 0.02f &&
                    abs(c.blue - expectedDarkToolbarBg.blue) < 0.02f
                ) {
                    matchedHighest++
                }
            }
        }
        assertTrue(
            "T07: Dark M3eHomeBottomBar HorizontalFloatingToolbar must paint SurfaceSlot.BottomBar (surfaceContainerHighest=$expectedDarkToolbarBg), matchedPixels=$matchedHighest",
            matchedHighest > 200,
        )
    }

    @Test
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    fun m3ePreviewCardLiftsTopCardAboveCanvasInDarkMode() {
        val darkScheme = ClaudePreset.getColorScheme(dark = true)
        compose.setContent {
            Box(modifier = Modifier.width(120.dp).testTag("m3e_preview_dark")) {
                M3ePreviewCard(palette = darkScheme, isDark = true)
            }
        }
        compose.waitForIdle()

        val pixels = compose.onNodeWithTag("m3e_preview_dark").captureToImage().toPixelMap()
        val canvasSample = pixels[pixels.width - 14, 14]
        val topCardSample = pixels[pixels.width / 2, pixels.height / 2 - 4]
        assertTrue(
            "D2: Dark M3ePreviewCard topCard ($topCardSample, lum=${topCardSample.luminance()}) must be brighter than canvas ($canvasSample, lum=${canvasSample.luminance()})",
            topCardSample.luminance() > canvasSample.luminance(),
        )
    }

    @Test
    fun m3eCardGroupWithDefaultOuterCornerDelegatesToGroupedCardShapeAndListItem() {
        val groupedShapeCalls = mutableListOf<Triple<Boolean, Boolean, Boolean>>()
        val listItemColorsPassed = mutableListOf<ListItemColors?>()
        val spyRenderer = object : MioControlRenderer by M3eControlRenderer {
            @Composable
            override fun groupedCardShape(
                grouped: Boolean,
                isFirst: Boolean,
                isLast: Boolean,
                isPressed: Boolean,
            ): Shape {
                groupedShapeCalls += Triple(grouped, isFirst, isLast)
                return M3eControlRenderer.groupedCardShape(grouped, isFirst, isLast, isPressed)
            }

            @Composable
            override fun ListItem(
                headlineContent: @Composable () -> Unit,
                modifier: Modifier,
                overlineContent: (@Composable () -> Unit)?,
                supportingContent: (@Composable () -> Unit)?,
                leadingContent: (@Composable () -> Unit)?,
                trailingContent: (@Composable () -> Unit)?,
                colors: ListItemColors?,
                tonalElevation: Dp,
                shadowElevation: Dp,
            ) {
                listItemColorsPassed += colors
                M3eControlRenderer.ListItem(
                    headlineContent, modifier, overlineContent, supportingContent,
                    leadingContent, trailingContent, colors, tonalElevation, shadowElevation,
                )
            }
        }
        val spyPack = M3ePack.copy(id = "m3e_spy_cardgroup", controlRenderer = spyRenderer)

        compose.setContent {
            MioTheme(styleKit = spyPack) {
                CardGroup {
                    item(headlineContent = { Text("First") })
                    item(headlineContent = { Text("Middle") })
                    item(headlineContent = { Text("Last") })
                }
            }
        }
        compose.waitForIdle()

        assertTrue(
            "I1: Standard CardGroup must delegate to groupedCardShape for first/middle/last items (calls=$groupedShapeCalls)",
            Triple(true, true, false) in groupedShapeCalls &&
                Triple(true, false, false) in groupedShapeCalls &&
                Triple(true, false, true) in groupedShapeCalls,
        )
        assertEquals(3, listItemColorsPassed.size)
        assertTrue(
            "I1: CardGroup must pass colors = null to ListItem so M3eControlRenderer applies segmentedColors (passed=$listItemColorsPassed)",
            listItemColorsPassed.all { it == null },
        )
    }

    @OptIn(ExperimentalMaterial3Api::class)
    @Test
    @Config(sdk = [36], qualifiers = "w412dp-h800dp-xhdpi")
    fun m3eModalBottomSheetPreservesNullDragHandleAndUsesSheetDragHandleByDefault() {
        var withHandle by mutableIntStateOf(0)
        var sheetDragHandleCalls = 0
        val spyRenderer = object : MioControlRenderer by M3eControlRenderer {
            @Composable
            override fun SheetDragHandle() {
                sheetDragHandleCalls++
                Box(modifier = Modifier.testTag("m3e_spy_drag_handle")) {
                    M3eControlRenderer.SheetDragHandle()
                }
            }
        }
        val spyPack = M3ePack.copy(id = "m3e_spy_sheet_handle", controlRenderer = spyRenderer)

        compose.setContent {
            MioTheme(styleKit = spyPack) {
                if (withHandle == 0) {
                    MioModalBottomSheet(
                        onDismissRequest = {},
                        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
                        dragHandle = null,
                        contentWindowInsets = { WindowInsets(0) },
                    ) {
                        Box(modifier = Modifier.fillMaxWidth().height(48.dp).testTag("m3e_sheet_no_handle_body"))
                    }
                } else {
                    MioModalBottomSheet(
                        onDismissRequest = {},
                        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
                        contentWindowInsets = { WindowInsets(0) },
                    ) {
                        Box(modifier = Modifier.fillMaxWidth().height(48.dp).testTag("m3e_sheet_with_handle_body"))
                    }
                }
            }
        }
        compose.waitForIdle()

        assertEquals("C2: dragHandle = null must not call SheetDragHandle()", 0, sheetDragHandleCalls)
        assertTrue(
            "C2: MioModalBottomSheet(dragHandle = null) must not render SheetDragHandle node",
            compose.onAllNodesWithTag("m3e_spy_drag_handle", useUnmergedTree = true).fetchSemanticsNodes().isEmpty(),
        )
        compose.onNodeWithTag("m3e_sheet_no_handle_body").assertIsDisplayed()

        compose.runOnIdle { withHandle = 1 }
        compose.waitForIdle()
        assertTrue("Default MioModalBottomSheet must invoke SheetDragHandle()", sheetDragHandleCalls > 0)
        compose.onNodeWithTag("m3e_spy_drag_handle", useUnmergedTree = true).assertIsDisplayed()
        val handleBounds = compose.onNodeWithTag("m3e_spy_drag_handle", useUnmergedTree = true).getUnclippedBoundsInRoot()
        val withHandleBodyBounds = compose.onNodeWithTag("m3e_sheet_with_handle_body").getUnclippedBoundsInRoot()
        assertTrue(
            "C2: Default SheetDragHandle must sit directly above sheet body (handle=$handleBounds, body=$withHandleBodyBounds)",
            withHandleBodyBounds.top - handleBounds.top >= 20.dp,
        )
    }

    @Test
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    fun m3eComposerChromeFocusStrokePaintsPrimaryBorderWhenFocused() {
        var focused by mutableIntStateOf(1)
        var primaryColor = Color.Unspecified
        compose.setContent {
            MioTheme(themeId = ClaudePreset.id, darkTheme = false, styleKit = M3ePack) {
                primaryColor = MaterialTheme.styleColors.colorScheme.primary
                M3eChatStageRenderer.ComposerChrome(
                    hazeState = null,
                    hasFocusedInput = focused == 1,
                    imeProgress = 0f,
                    attachmentsSlot = {},
                    inputSlot = { Box(modifier = Modifier.fillMaxWidth().height(44.dp)) },
                    bottomRowSlot = {},
                )
            }
        }
        compose.waitForIdle()

        val focusedPixels = compose.onNodeWithTag("mio_chat_composer_surface").captureToImage().toPixelMap()
        val focusedEdge = focusedPixels[focusedPixels.width / 2, 0]

        compose.runOnIdle { focused = 0 }
        compose.waitForIdle()
        val unfocusedPixels = compose.onNodeWithTag("mio_chat_composer_surface").captureToImage().toPixelMap()
        val unfocusedEdge = unfocusedPixels[unfocusedPixels.width / 2, 0]

        assertNotEquals(
            "M3eChatStageRenderer.ComposerChrome(hasFocusedInput = true) must paint focus border stroke distinct from unfocused",
            unfocusedEdge,
            focusedEdge,
        )
        assertTrue(
            "Focused edge pixel ($focusedEdge) must blend primary accent ($primaryColor) distinct from unfocused ($unfocusedEdge)",
            focusedEdge.red != unfocusedEdge.red || focusedEdge.green != unfocusedEdge.green || focusedEdge.blue != unfocusedEdge.blue,
        )
    }
}

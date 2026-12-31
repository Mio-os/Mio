package com.mine.mio.feature.chat

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CutCornerShape
import androidx.compose.foundation.text.selection.TextSelectionColors
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import com.mine.mio.core.designsystem.theme.MioTheme
import com.mine.mio.core.designsystem.theme.style.ColorSpec
import com.mine.mio.core.designsystem.theme.style.CompiledSurfacePack
import com.mine.mio.core.designsystem.theme.style.CompiledSurfaceSemantics
import com.mine.mio.core.designsystem.theme.style.ContinuousRoundedCornerShape
import com.mine.mio.core.designsystem.theme.style.CornerCurve
import com.mine.mio.core.designsystem.theme.style.FillSpec
import com.mine.mio.core.designsystem.theme.style.LocalComposerSurfaceOverlay
import com.mine.mio.core.designsystem.theme.style.MioChatStageRenderer
import com.mine.mio.core.designsystem.theme.style.StylePack
import com.mine.mio.core.designsystem.theme.style.StylePackTokens
import com.mine.mio.core.designsystem.theme.style.StyleSettingKeys
import com.mine.mio.core.designsystem.theme.style.StyleShapeTokens
import com.mine.mio.core.designsystem.theme.style.StyleTuningSchema
import com.mine.mio.core.designsystem.theme.style.SurfaceSlot
import com.mine.mio.core.designsystem.theme.style.SurfaceSpec
import com.mine.mio.core.designsystem.theme.style.SurfaceSpecPack
import com.mine.mio.core.designsystem.theme.style.packs.liquidglass.LiquidGlassPack
import com.mine.mio.core.designsystem.theme.style.packs.original.MioOriginalPack
import com.mine.mio.core.designsystem.theme.style.packs.original.OriginalChatStageRenderer
import com.mine.mio.core.designsystem.theme.style.resolveStyleBoolSetting
import com.mine.mio.core.model.StyleTuningValue
import com.mine.mio.core.model.ChatMessage
import com.mine.mio.core.model.ChatMessagePart
import com.mine.mio.core.model.ChatRole
import com.mine.mio.core.model.MessageSource
import com.mine.mio.feature.chat.component.ChatScaffoldContent
import com.mine.mio.feature.chat.composer.ComposerBindings
import com.mine.mio.feature.chat.message.BubbleGroupPosition
import com.mine.mio.feature.chat.message.LocalMessageInteraction
import com.mine.mio.feature.chat.message.LocalNativeSelectionContainerColors
import com.mine.mio.feature.chat.message.LocalSelectionContainerActive
import com.mine.mio.feature.chat.message.MessageDisplayConfig
import com.mine.mio.feature.chat.message.MessageInteraction
import com.mine.mio.feature.chat.message.MessageInteractionState
import com.mine.mio.feature.chat.message.MessageList
import com.mine.mio.feature.chat.message.MessageSelectionBody
import com.mine.mio.feature.chat.message.chatBubbleShapeForPack
import com.mine.mio.feature.chat.message.effectiveMessageSurfaceVisible
import com.mine.mio.feature.chat.message.parts.BubbleParts
import com.mine.mio.feature.chat.pipeline.PreparedChatContent
import com.mine.mio.feature.chat.pipeline.PreparedMessage
import com.mine.mio.feature.chat.viewstate.SavedScroll
import com.mine.mio.feature.chat.viewstate.SavedScrollStore
import dev.chrisbanes.haze.HazeState
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * T13 默认标准主舞台与全时间线文档流一致性回归测试：
 * 1. `OriginalChatStageRenderer` 真实挂载 `ChatScaffoldContent` + `ChatDrawer`、离屏层内真实执行 `LocalComposerSurfaceOverlay` 与 `CutCornerShape`/超椭圆曲率保留；
 * 2. 独立 `BubbleParts(isUser = false)` 经由 `chatStageRenderer.MessageFrame` 渲染且服从 `suspendMessageBubble`；
 * 3. `suspendMessageBubble = true` 下全部时间线行（用户/助手/底栏/摘要/事件触发卡）与 `NativeMessageSelection` / `applyEffectivePreferences` 统一收口零分裂。
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], qualifiers = "w393dp-h840dp-xhdpi")
class ChatStageStandardRegressionTest {

    @get:Rule
    val compose = createComposeRule()

    @Before
    fun setUp() {
        ChatStageTestHarness.start()
    }

    @After
    fun tearDown() {
        ChatStageTestHarness.stop()
    }

    @Test
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    fun t13_standardChatStageRendererMountsScaffoldAndDrawerWithCutoutAndShapePreservation() {
        var menuClicks = 0
        var newChatClicks = 0
        var standardOverlayDrawn = false
        val overlayProbe = Modifier.drawWithContent {
            standardOverlayDrawn = true
            drawContent()
        }
        val composerShapesSeen = mutableListOf<Shape>()
        val drawerRoundedShapesSeen = mutableListOf<Shape>()
        val drawerSquareShapesSeen = mutableListOf<Shape>()

        val userMsg = ChatMessage("u-std", ChatRole.User, listOf(ChatMessagePart.Text("标准主舞台用户消息")))
        val assistantMsg = ChatMessage("a-std", ChatRole.Assistant, listOf(ChatMessagePart.Text("标准主舞台助手回复")))
        val preparedPages = MutableStateFlow(
            mapOf(
                "s-std" to PreparedChatContent(
                    messages = listOf(userMsg, assistantMsg),
                    versions = mapOf("u-std" to listOf("u-std"), "a-std" to listOf("a-std")),
                    bodies = mapOf(
                        "u-std" to PreparedMessage.plain(userMsg, markdownEnabled = true, latexEnabled = false),
                        "a-std" to PreparedMessage.plain(assistantMsg, markdownEnabled = true, latexEnabled = false),
                    ),
                    hasOlder = false,
                    newerCount = 0,
                ),
            ),
        )

        val cutCornerPack = buildSurfaceSpyPack(
            id = "test_cut_corner_standard_stage",
            shapes = MioOriginalPack.tokens.shapes.copy(
                container = CutCornerShape(12.dp),
                control = CutCornerShape(8.dp),
                pill = CutCornerShape(12.dp),
                avatar = CutCornerShape(8.dp),
                bubble = CutCornerShape(12.dp),
                overlay = CutCornerShape(12.dp),
            ),
            onSlotSurface = { slot, shape ->
                if (slot == SurfaceSlot.Composer) composerShapesSeen += shape
            },
        )
        val drawerRoundedPack = buildSurfaceSpyPack(
            id = "test_cut_drawer_rounded",
            shapes = cutCornerPack.tokens.shapes,
            onSlotSurface = { slot, shape -> if (slot == SurfaceSlot.DialogSurface) drawerRoundedShapesSeen += shape },
        )
        val drawerSquarePack = buildSurfaceSpyPack(
            id = "test_cut_drawer_square",
            shapes = cutCornerPack.tokens.shapes,
            onSlotSurface = { slot, shape -> if (slot == SurfaceSlot.DialogSurface) drawerSquareShapesSeen += shape },
        )

        compose.setContent {
            Column(Modifier.fillMaxSize()) {
                // 1. 原风默认 StandardChatStageRenderer 真入口挂载 ChatScaffoldContent + ChatDrawer
                Box(Modifier.weight(1f).fillMaxWidth()) {
                    MioTheme(styleKit = MioOriginalPack, darkTheme = false) {
                        ChatScaffoldContent(
                            chrome = ChatChromeState(sessionId = "s-std", hasMessages = true),
                            composer = ComposerBindings(modelName = "GPT-4o"),
                            displayConfig = MessageDisplayConfig(assistantName = "Mio", avatarSurge = false),
                            preparedPagesFlow = preparedPages,
                            onMenuClick = { menuClicks += 1 },
                            onNewChatClick = { newChatClicks += 1 },
                            onRegenerate = {}, onSwipeVersion = { _, _ -> }, onDeleteMessage = {},
                            onEditMessage = { _, _ -> }, onLoadPage = {},
                        )
                    }
                }
                Box(Modifier.height(100.dp).fillMaxWidth()) {
                    MioTheme(styleKit = MioOriginalPack, darkTheme = false) {
                        ChatDrawer(active = false, onSessionClick = {}, roundedEnd = true)
                    }
                }
                // 2. OriginalChatStageRenderer.ComposerChrome / DrawerChrome 保留 CutCornerShape 且离屏执行 LocalComposerSurfaceOverlay
                MioTheme(styleKit = cutCornerPack, darkTheme = false) {
                    CompositionLocalProvider(LocalComposerSurfaceOverlay provides overlayProbe) {
                        OriginalChatStageRenderer.ComposerChrome(
                            hazeState = null,
                            hasFocusedInput = false,
                            imeProgress = 0f,
                            modifier = Modifier.testTag("standard_composer_overlay_host"),
                            attachmentsSlot = {},
                            inputSlot = {},
                            bottomRowSlot = { Text("cutout") },
                        )
                    }
                }
                MioTheme(styleKit = drawerRoundedPack, darkTheme = false) {
                    Box(Modifier.height(40.dp)) {
                        OriginalChatStageRenderer.DrawerChrome(roundedEnd = true) { Text("drawer-rounded") }
                    }
                }
                MioTheme(styleKit = drawerSquarePack, darkTheme = false) {
                    Box(Modifier.height(40.dp)) {
                        OriginalChatStageRenderer.DrawerChrome(roundedEnd = false) { Text("drawer-square") }
                    }
                }
            }
        }
        compose.waitForIdle()

        compose.onNodeWithTag("mio_chat_menu").assertIsDisplayed().performClick()
        compose.onNodeWithTag("mio_chat_new").assertIsDisplayed().performClick()
        compose.onNodeWithTag("mio_chat_input").assertIsDisplayed()
        compose.onNodeWithTag("mio_chat_send_stop").assertIsDisplayed()
        compose.onNodeWithTag("mio_chat_decor_pill").assertIsDisplayed()
        assertEquals(1, menuClicks)
        assertEquals(1, newChatClicks)

        compose.onNodeWithTag("standard_composer_overlay_host").captureToImage()
        assertTrue(
            "StandardChatStageRenderer.ComposerChrome must execute LocalComposerSurfaceOverlay during draw",
            standardOverlayDrawn,
        )
        val surfaceModifiers = compose.onNode(
            hasTestTag("mio_chat_composer_surface") and hasAnyAncestor(hasTestTag("standard_composer_overlay_host")),
            useUnmergedTree = true,
        ).fetchSemanticsNode().layoutInfo.getModifierInfo()
        val offscreenIdx = surfaceModifiers.indexOfFirst { it.modifier.javaClass.simpleName == "BlockGraphicsLayerElement" }
        val overlayIdx = surfaceModifiers.indexOfFirst { it.modifier == overlayProbe }
        assertTrue(
            "mio_chat_composer_surface must apply BlockGraphicsLayerElement before LocalComposerSurfaceOverlay ($surfaceModifiers)",
            offscreenIdx >= 0 && overlayIdx > offscreenIdx,
        )
        assertTrue("StandardChatStageRenderer.ComposerChrome must preserve CutCornerShape, got $composerShapesSeen", composerShapesSeen.any { it is CutCornerShape })
        assertTrue("StandardChatStageRenderer.DrawerChrome(roundedEnd=true) must preserve CutCornerShape, got $drawerRoundedShapesSeen", drawerRoundedShapesSeen.any { it is CutCornerShape })
        assertTrue("StandardChatStageRenderer.DrawerChrome(roundedEnd=false) must emit RectangleShape, got $drawerSquareShapesSeen", drawerSquareShapesSeen.all { it == RectangleShape })

        // 3. bubbleToken 为 ContinuousRoundedCornerShape 时，即便 cornerCurve=Circular 也优先保留超椭圆
        val squircleBubbleTokens = MioOriginalPack.tokens.copy(
            shapes = StyleShapeTokens.fromGeometry(
                xsCorner = MioOriginalPack.shapes.xsCorner,
                smallCorner = 8.dp,
                mediumCorner = 12.dp,
                largeCorner = 16.dp,
                groupOuterCorner = 20.dp,
                groupInnerCorner = 4.dp,
                groupItemSpacing = 2.dp,
                bubbleTailCorner = MioOriginalPack.shapes.bubbleTailCorner,
                cornerCurve = CornerCurve.Circular,
                bubble = ContinuousRoundedCornerShape(16.dp),
            ),
        )
        val resolvedSquircle = chatBubbleShapeForPack(squircleBubbleTokens, isUser = false, position = BubbleGroupPosition.Solo)
        assertTrue("bubbleToken=ContinuousRoundedCornerShape must stay ContinuousRoundedCornerShape, got $resolvedSquircle", resolvedSquircle is ContinuousRoundedCornerShape)
    }

    @Test
    fun t13_standaloneBubblePartsAssistantDelegatesToMessageFrame() {
        val frameCalls = mutableListOf<Pair<Boolean, Boolean>>()
        var showBubble by mutableStateOf(false)
        val spyStage = object : MioChatStageRenderer by OriginalChatStageRenderer {
            @Composable
            override fun MessageFrame(
                isUser: Boolean, openTop: Boolean, openBottom: Boolean, isSliced: Boolean,
                surfaceVisible: Boolean, hazeState: HazeState?, shape: Shape, modifier: Modifier,
                content: @Composable () -> Unit,
            ) {
                SideEffect { frameCalls += isUser to surfaceVisible }
                OriginalChatStageRenderer.MessageFrame(
                    isUser, openTop, openBottom, isSliced, surfaceVisible, hazeState, shape, modifier, content,
                )
            }
        }
        val multiBatchMsg = ChatMessage(
            id = "a-standalone",
            role = ChatRole.Assistant,
            parts = listOf(
                ChatMessagePart.Text("第一批次独立正文"),
                ChatMessagePart.Tool("read_file", "ok", toolCallId = "t1"),
                ChatMessagePart.Text("第二批次独立正文"),
            ),
        )
        val prepared = PreparedMessage.plain(multiBatchMsg, markdownEnabled = true, latexEnabled = false)

        compose.setContent {
            val pack = MioOriginalPack.copy(
                id = "test_standalone_bubble_parts",
                label = "Standalone BubbleParts Spy",
                description = "Verifies standalone BubbleParts routes through MessageFrame",
                chatStageRenderer = spyStage,
            )
            MioTheme(
                styleKit = pack,
                darkTheme = false,
                tuning = mapOf(StyleSettingKeys.SHOW_MESSAGE_BUBBLE to StyleTuningValue.BoolVal(showBubble)),
            ) {
                BubbleParts(
                    prepared = prepared,
                    isUser = false,
                    config = MessageDisplayConfig(markdownEnabled = true, latexEnabled = false, messageBubble = true),
                    messageId = "a-standalone",
                )
            }
        }
        compose.waitForIdle()

        assertEquals("Standalone multi-step BubbleParts(isUser=false) must route through 1 unified MessageFrame, got ${frameCalls.size}", 1, frameCalls.size)
        assertTrue("All calls must have isUser=false", frameCalls.all { !it.first })
        assertTrue("show_message_bubble=false must pass surfaceVisible=false", frameCalls.all { !it.second })
        compose.waitUntil(timeoutMillis = 5_000) {
            compose.onAllNodesWithText("第一批次独立正文").fetchSemanticsNodes().isNotEmpty() &&
                compose.onAllNodesWithText("第二批次独立正文").fetchSemanticsNodes().isNotEmpty()
        }
        compose.onNodeWithText("第一批次独立正文").assertIsDisplayed()
        compose.onNodeWithText("第二批次独立正文").assertIsDisplayed()

        frameCalls.clear()
        compose.runOnIdle { showBubble = true }
        compose.waitForIdle()
        assertTrue("show_message_bubble=true must re-invoke MessageFrame with surfaceVisible=true: $frameCalls", frameCalls.any { !it.first && it.second })
    }

    @Test
    fun t13_autonomousShowMessageBubbleUnifiesLocalMessageSurfaceVisibleAcrossAllTimelineRowsAndSelection() {
        // 1. OS 自治纯函数：未声明 show_message_bubble 的风格包即便注入 true 也恒返 false
        val strippedPack = MioOriginalPack.copy(id = "test_stripped_bubble_pack", tuningSchema = StyleTuningSchema.Empty)
        assertFalse(
            "Undeclared show_message_bubble must fail closed to false",
            resolveStyleBoolSetting(strippedPack, mapOf(StyleSettingKeys.SHOW_MESSAGE_BUBBLE to StyleTuningValue.BoolVal(true)), StyleSettingKeys.SHOW_MESSAGE_BUBBLE),
        )
        assertTrue(
            "Declared show_message_bubble defaults to true on MioOriginalPack",
            resolveStyleBoolSetting(MioOriginalPack, emptyMap(), StyleSettingKeys.SHOW_MESSAGE_BUBBLE),
        )

        // 2. 完整时间线（用户行 / 助手行+底栏交付 / 摘要卡行 / 事件触发卡行）在 show_message_bubble=false 下统一 untinted 零撕裂
        val tintedSlotsObserved = linkedSetOf<SurfaceSlot>()
        val userDocOnlySlotsObserved = linkedSetOf<SurfaceSlot>()
        var showBubble by mutableStateOf(false)
        var observedEffectiveVisible: Boolean? = null

        val userMsg = ChatMessage("u-all", ChatRole.User, listOf(ChatMessagePart.Text("用户消息")))
        val userDocOnlyMsg = ChatMessage(
            id = "u-doc-only",
            role = ChatRole.User,
            parts = listOf(ChatMessagePart.Document("file:///tmp/user-doc.pdf", "user-doc.pdf")),
        )
        val assistantMsg = ChatMessage(
            id = "a-all",
            role = ChatRole.Assistant,
            parts = listOf(
                ChatMessagePart.Text("助手正文内容"),
                ChatMessagePart.Deliverable(path = "file:///tmp/report.md", description = "产出报告"),
            ),
        )
        val summaryMsg = ChatMessage(
            id = "sum-all",
            role = ChatRole.Assistant,
            parts = listOf(ChatMessagePart.Summary("上下文压缩摘要", "u-all", "a-all", createdAt = 1_000L)),
        )
        val eventMsg = ChatMessage(
            id = "ev-all",
            role = ChatRole.User,
            parts = listOf(ChatMessagePart.Text("定时巡检触发正文")),
            source = MessageSource.SCHEDULE,
            createdAt = 2_000L,
        )
        val allMessages = listOf(userMsg, assistantMsg, summaryMsg, eventMsg)
        val prepared = allMessages.associate { it.id to PreparedMessage.plain(it, markdownEnabled = true, latexEnabled = false) }
        val userDocPrepared = mapOf("u-doc-only" to PreparedMessage.plain(userDocOnlyMsg, markdownEnabled = false, latexEnabled = false))
        val topAnchor = object : SavedScrollStore {
            private val map = mutableMapOf(
                "s-all-rows" to SavedScroll("u-all", 0),
                "s-user-doc" to SavedScroll("u-doc-only", 0),
                "s-liquid-sel" to SavedScroll("u-liquid-sel", 0),
            )
            override fun get(sessionId: String): SavedScroll? = map[sessionId]
            override fun set(sessionId: String, value: SavedScroll) { map[sessionId] = value }
            override fun remove(sessionId: String) { map.remove(sessionId) }
        }

        // 3. 真实 MessageList → MessageListBody → NativeMessageSelection 选区链路（绝不自产自销局部变量）：
        //    通过 LiquidGlass 列表内 MessageFrame 捕获真实 LocalMessageInteraction 与 LocalNativeSelectionContainerColors。
        val linkSample = "选区验证 https://suspend-check.example.com"
        val liquidUserMsg = ChatMessage("u-liquid-sel", ChatRole.User, listOf(ChatMessagePart.Text(linkSample)))
        val liquidPrepared = mapOf("u-liquid-sel" to PreparedMessage.plain(liquidUserMsg, markdownEnabled = true, latexEnabled = false))
        var capturedListInteraction: MessageInteractionState? = null
        var selectionContainerColorsObserved: TextSelectionColors? = null
        var selectionContainerActiveObserved: Boolean? = null
        var liquidScheme: ColorScheme? = null

        val liquidSelectionSpyStage = object : MioChatStageRenderer by OriginalChatStageRenderer {
            @Composable
            override fun MessageFrame(
                isUser: Boolean, openTop: Boolean, openBottom: Boolean, isSliced: Boolean,
                surfaceVisible: Boolean, hazeState: HazeState?, shape: Shape, modifier: Modifier,
                content: @Composable () -> Unit,
            ) {
                val interaction = LocalMessageInteraction.current
                val containerColors = LocalNativeSelectionContainerColors.current
                val active = LocalSelectionContainerActive.current
                SideEffect {
                    if (isUser) {
                        capturedListInteraction = interaction
                        selectionContainerColorsObserved = containerColors
                        selectionContainerActiveObserved = active
                    }
                }
                OriginalChatStageRenderer.MessageFrame(
                    isUser, openTop, openBottom, isSliced, surfaceVisible, hazeState, shape, modifier, content,
                )
            }
        }

        compose.setContent {
            val bubbleTuning = mapOf(StyleSettingKeys.SHOW_MESSAGE_BUBBLE to StyleTuningValue.BoolVal(showBubble))
            val spyPack = buildSurfaceSpyPack(
                id = "test_unified_surface_visible_$showBubble",
                onSlotSurface = { slot, _ -> tintedSlotsObserved += slot },
            )
            val userDocPack = buildSurfaceSpyPack(
                id = "test_user_doc_surface_visible_$showBubble",
                onSlotSurface = { slot, _ -> userDocOnlySlotsObserved += slot },
            )
            Column(Modifier.width(393.dp).height(1400.dp)) {
                Box(Modifier.weight(1f).fillMaxWidth()) {
                    MioTheme(styleKit = spyPack, darkTheme = false, tuning = bubbleTuning) {
                        val cfg = MessageDisplayConfig(
                            assistantName = "Mio", markdownEnabled = true, latexEnabled = false,
                            avatarSurge = false, messageBubble = true,
                        )
                        val vis = effectiveMessageSurfaceVisible(cfg)
                        SideEffect { observedEffectiveVisible = vis }
                        MessageList(
                            messages = allMessages,
                            preparedMessages = prepared,
                            config = cfg,
                            innerPadding = PaddingValues(bottom = 16.dp),
                            sessionId = "s-all-rows",
                            savedScroll = topAnchor,
                        )
                    }
                }
                // 独立仅含用户文档附件的 MessageList：唯一 ControlInset 消费者是 UserBubbleRowItem → DocumentAttachment（不经 UserBodyBubble），堵死二次行变异逃逸
                Box(Modifier.height(110.dp).fillMaxWidth()) {
                    MioTheme(styleKit = userDocPack, darkTheme = false, tuning = bubbleTuning) {
                        MessageList(
                            messages = listOf(userDocOnlyMsg),
                            preparedMessages = userDocPrepared,
                            config = MessageDisplayConfig(markdownEnabled = false, latexEnabled = false, avatarSurge = false, messageBubble = true),
                            innerPadding = PaddingValues(bottom = 8.dp),
                            sessionId = "s-user-doc",
                            savedScroll = topAnchor,
                        )
                    }
                }
                // 真实 MessageList → MessageListBody → NativeMessageSelection 选区容器链路（LiquidGlass）
                Box(Modifier.height(140.dp).fillMaxWidth()) {
                    MioTheme(
                        styleKit = LiquidGlassPack.copy(
                            chatStageRenderer = liquidSelectionSpyStage,
                        ),
                        darkTheme = false,
                        tuning = bubbleTuning,
                    ) {
                        liquidScheme = MaterialTheme.colorScheme
                        MessageList(
                            messages = listOf(liquidUserMsg),
                            preparedMessages = liquidPrepared,
                            config = MessageDisplayConfig(markdownEnabled = true, latexEnabled = false, avatarSurge = false, messageBubble = true),
                            innerPadding = PaddingValues(bottom = 8.dp),
                            sessionId = "s-liquid-sel",
                            savedScroll = topAnchor,
                        )
                    }
                }
            }
        }
        compose.waitForIdle()

        // 触发真实 MessageList 内置 MessageInteractionState 进入用户消息 Selecting 态
        val listInteraction = requireNotNull(capturedListInteraction) { "MessageList must provide LocalMessageInteraction" }
        compose.runOnIdle {
            listInteraction.open("u-liquid-sel#u", IntOffset.Zero, Offset.Zero)
            val menu = listInteraction.active as MessageInteraction.Menu
            listInteraction.select(
                menu,
                liquidUserMsg,
                MessageSelectionBody(listOf(linkSample), markdownEnabled = true, latexEnabled = false),
            )
        }
        compose.waitForIdle()

        val messageContentSlots = setOf(
            SurfaceSlot.UserBubble,
            SurfaceSlot.AssistantBubble,
            SurfaceSlot.ControlInset,
            SurfaceSlot.Summary,
            SurfaceSlot.FoldedBox,
        )
        fun readLinkColor(): Color? {
            val node = compose.onNodeWithText("https://suspend-check.example.com", substring = true).fetchSemanticsNode()
            val annotated = node.config[SemanticsProperties.Text].first()
            val start = annotated.text.indexOf("https://suspend-check.example.com")
            val end = start + "https://suspend-check.example.com".length
            return annotated.spanStyles
                .lastOrNull { it.start <= start && it.end >= end && it.item.color != Color.Unspecified }
                ?.item?.color
        }

        val scheme = requireNotNull(liquidScheme)
        assertEquals("effectiveMessageSurfaceVisible must be false under suspendMessageBubble=true", false, observedEffectiveVisible)
        assertEquals("MessageList NativeMessageSelection must activate SelectionContainer", true, selectionContainerActiveObserved)
        assertTrue(
            "All 5 timeline content surfaces (User/Assistant/FooterDeliverable/Summary/EventTrigger) must be untinted under suspendMessageBubble=true, got $tintedSlotsObserved",
            (tintedSlotsObserved intersect messageContentSlots).isEmpty(),
        )
        assertFalse(
            "UserBubbleRowItem DocumentAttachment must NOT paint ControlInset when suspendMessageBubble=true, got $userDocOnlySlotsObserved",
            SurfaceSlot.ControlInset in userDocOnlySlotsObserved,
        )
        assertNotEquals(
            "MessageList -> NativeMessageSelection container handle color must NOT be onPrimary when suspendMessageBubble=true",
            scheme.onPrimary,
            requireNotNull(selectionContainerColorsObserved).handleColor,
        )
        assertEquals(
            "LiquidGlass UserBodyBubble link must fall back to primary when suspendMessageBubble=true",
            scheme.primary,
            readLinkColor(),
        )

        // 对照验证：开启 show_message_bubble 后，全部 5 类时间线表面 + 独立用户文档卡恢复着色，真实 MessageList 选区容器手柄与链接色均恢复 onPrimary
        tintedSlotsObserved.clear()
        userDocOnlySlotsObserved.clear()
        compose.runOnIdle { showBubble = true }
        compose.waitForIdle()

        assertEquals("effectiveMessageSurfaceVisible must flip to true when show_message_bubble=true", true, observedEffectiveVisible)
        assertEquals(
            "All 5 timeline row surface slots must tint when show_message_bubble=true",
            messageContentSlots,
            tintedSlotsObserved intersect messageContentSlots,
        )
        assertTrue(
            "UserBubbleRowItem DocumentAttachment must paint ControlInset when show_message_bubble=true, got $userDocOnlySlotsObserved",
            SurfaceSlot.ControlInset in userDocOnlySlotsObserved,
        )
        assertEquals(
            "MessageList -> NativeMessageSelection container handle color must flip to onPrimary when bubble surface is visible",
            scheme.onPrimary,
            requireNotNull(selectionContainerColorsObserved).handleColor,
        )
        assertEquals(
            "LiquidGlass UserBodyBubble link must switch back to high-contrast onPrimary when bubble surface is visible",
            scheme.onPrimary,
            readLinkColor(),
        )
    }

    private fun buildSurfaceSpyPack(
        id: String,
        shapes: StyleShapeTokens = MioOriginalPack.tokens.shapes,
        onSlotSurface: (SurfaceSlot, Shape) -> Unit,
    ): StylePack = MioOriginalPack.copy(
        id = id,
        label = id,
        description = "Surface spy pack",
        tokens = MioOriginalPack.tokens.copy(shapes = shapes),
        surfaceCompiler = { palette, isDark, tuning, allowGlass ->
            val base = MioOriginalPack.surfaceCompiler(palette, isDark, tuning, allowGlass)
            val specs = SurfaceSpecPack(
                SurfaceSlot.entries.associateWith { slot ->
                    SurfaceSpec(
                        fill = FillSpec.Solid(ColorSpec.Absolute(0xFFE0E0E0)),
                        customModifier = { shape -> onSlotSurface(slot, shape); this },
                    )
                },
            )
            CompiledSurfacePack(specs, specs, base.semantics.copy(supportsGlass = false))
        },
    )
}

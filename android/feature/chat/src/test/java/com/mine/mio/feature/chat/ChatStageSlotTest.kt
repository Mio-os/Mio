package com.mine.mio.feature.chat

import android.graphics.Bitmap
import android.graphics.Color as AndroidColor
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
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
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Outline
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import com.mine.mio.core.designsystem.theme.MioTheme
import com.mine.mio.core.designsystem.theme.style.ColorSpec
import com.mine.mio.core.designsystem.theme.style.CompiledSurfacePack
import com.mine.mio.core.designsystem.theme.style.CompiledSurfaceSemantics
import com.mine.mio.core.designsystem.theme.style.ContinuousRoundedCornerShape
import com.mine.mio.core.designsystem.theme.style.CornerCurve
import com.mine.mio.core.designsystem.theme.style.DefaultControlRenderer
import com.mine.mio.core.designsystem.theme.style.DelegatingChatStageRenderer
import com.mine.mio.core.designsystem.theme.style.FillSpec
import com.mine.mio.core.designsystem.theme.style.LocalComposerSurfaceOverlay
import com.mine.mio.core.designsystem.theme.style.LocalEffectiveEffectPreferences
import com.mine.mio.core.designsystem.theme.style.LocalInsideGlassSurface
import com.mine.mio.core.designsystem.theme.style.LocalStaticBlurredBackdrop
import com.mine.mio.core.designsystem.theme.style.LocalSurfaceEngine
import com.mine.mio.core.designsystem.theme.style.MotionParadigm
import com.mine.mio.core.designsystem.theme.style.PreferenceSuspensions
import com.mine.mio.core.designsystem.theme.style.StandardChatStageRenderer
import com.mine.mio.core.designsystem.theme.style.StaticBackdropMode
import com.mine.mio.core.designsystem.theme.style.StaticBlurredBackdropState
import com.mine.mio.core.designsystem.theme.style.StrokeSpec
import com.mine.mio.core.designsystem.theme.style.StyleMotionTokens
import com.mine.mio.core.designsystem.theme.style.StylePack
import com.mine.mio.core.designsystem.theme.style.StylePackTokens
import com.mine.mio.core.designsystem.theme.style.StyleShapeTokens
import com.mine.mio.core.designsystem.theme.style.SurfaceFill
import com.mine.mio.core.designsystem.theme.style.SurfaceSlot
import com.mine.mio.core.designsystem.theme.style.packs.liquidglass.LiquidGlassPack
import com.mine.mio.core.designsystem.theme.style.packs.original.MioOriginalPack
import com.mine.mio.core.designsystem.theme.style.SurfaceSpec
import com.mine.mio.core.designsystem.theme.style.SurfaceSpecPack
import com.mine.mio.core.model.ChatMessage
import com.mine.mio.core.model.ChatMessagePart
import com.mine.mio.core.model.ChatRole
import com.mine.mio.feature.chat.component.ChatScaffoldContent
import com.mine.mio.feature.chat.composer.ComposerBar
import com.mine.mio.feature.chat.composer.ComposerBindings
import com.mine.mio.feature.chat.message.BubbleGroupPosition
import com.mine.mio.feature.chat.message.ChatMessageListTestTag
import com.mine.mio.feature.chat.message.GeneratingIndicator
import com.mine.mio.feature.chat.message.GeneratingIndicatorTag
import com.mine.mio.feature.chat.message.LoadOlderChip
import com.mine.mio.feature.chat.message.MessageDisplayConfig
import com.mine.mio.feature.chat.message.MessageList
import com.mine.mio.feature.chat.message.UserBodyBubble
import com.mine.mio.feature.chat.message.chatBubbleShape
import com.mine.mio.feature.chat.message.parts.ProcessExecutionSheetTag
import com.mine.mio.feature.chat.message.parts.turnProcessPillTag
import com.mine.mio.feature.chat.pipeline.PreparedChatContent
import com.mine.mio.feature.chat.pipeline.PreparedMessage
import dev.chrisbanes.haze.HazeState
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File

/**
 * T13 真入口测试：验证 `MioChatStageRenderer` 五大主舞台插槽、加载指示器控件插槽、
 * 原风长文切片与嵌套玻璃降级护栏、H20 正向列表，以及 `ChatTurnPresentation` 消费 `StylePack` 气泡曲率。
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], qualifiers = "w393dp-h840dp-xhdpi")
class ChatStageSlotTest {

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

    private data class MessageFrameCall(
        val isUser: Boolean,
        val openTop: Boolean,
        val openBottom: Boolean,
        val isSliced: Boolean,
        val surfaceVisible: Boolean,
        val shape: Shape,
    )

    @Test
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    fun t13_customDocumentFlowChatStagePackInterceptsAllFiveStageSlots() {
        val messageCalls = mutableListOf<MessageFrameCall>()
        var topBarHits = 0
        var composerHits = 0
        var drawerHits = 0
        var pillHits = 0
        var menuClicks = 0
        var newChatClicks = 0
        var latestPillExpanded: Boolean? = null
        var customOverlayDrawn = false
        var observedTopInsetHeight: Dp? = null
        var dynamicTopBarHeight by mutableStateOf(48.dp)
        lateinit var testDensity: Density

        val documentFlowRenderer = object : DelegatingChatStageRenderer(StandardChatStageRenderer) {
            override val topBarHeight: Dp
                get() = dynamicTopBarHeight

            @Composable
            override fun TopBar(
                topInsetHeight: Dp, hazeState: HazeState?, modifier: Modifier,
                leadingSlot: @Composable RowScope.() -> Unit,
                titleSlot: @Composable RowScope.() -> Unit,
                trailingSlot: @Composable RowScope.() -> Unit,
            ) {
                SideEffect {
                    topBarHits += 1
                    observedTopInsetHeight = topInsetHeight
                }
                Row(
                    modifier = modifier.fillMaxWidth().padding(top = topInsetHeight)
                        .border(2.dp, Color.Black, RectangleShape).background(Color.White, RectangleShape)
                        .testTag("custom_stage_topbar"),
                ) { leadingSlot(); titleSlot(); trailingSlot() }
            }

            @Composable
            override fun MessageFrame(
                isUser: Boolean, openTop: Boolean, openBottom: Boolean, isSliced: Boolean,
                surfaceVisible: Boolean, hazeState: HazeState?, shape: Shape, modifier: Modifier,
                content: @Composable () -> Unit,
            ) {
                SideEffect {
                    messageCalls += MessageFrameCall(isUser, openTop, openBottom, isSliced, surfaceVisible, shape)
                }
                val tag = if (isUser) "custom_stage_msg_user" else "custom_stage_msg_assistant"
                Box(modifier.fillMaxWidth().border(1.dp, Color.Black, RectangleShape).testTag(tag)) { content() }
            }

            @Composable
            override fun ComposerChrome(
                hazeState: HazeState?, hasFocusedInput: Boolean, imeProgress: Float, modifier: Modifier,
                attachmentsSlot: @Composable () -> Unit,
                inputSlot: @Composable () -> Unit,
                bottomRowSlot: @Composable () -> Unit,
            ) {
                SideEffect { composerHits += 1 }
                Column(
                    modifier = modifier.fillMaxWidth()
                        .border(2.dp, Color.Black, RectangleShape).background(Color.White, RectangleShape)
                        .testTag("custom_stage_composer"),
                ) { attachmentsSlot(); inputSlot(); bottomRowSlot() }
            }

            @Composable
            override fun DrawerChrome(modifier: Modifier, roundedEnd: Boolean, content: @Composable ColumnScope.() -> Unit) {
                SideEffect { drawerHits += 1 }
                Column(
                    modifier = modifier.width(280.dp)
                        .border(2.dp, Color.Black, RectangleShape).background(Color.White, RectangleShape)
                        .testTag("custom_stage_drawer"),
                    content = content,
                )
            }

            @Composable
            override fun TurnProcessPill(
                label: String, running: Boolean, expanded: Boolean, onClick: () -> Unit,
                modifier: Modifier, failed: Boolean, hazeState: HazeState?, leadingIcon: ImageVector?,
            ) {
                SideEffect {
                    pillHits += 1
                    latestPillExpanded = expanded
                }
                Box(Modifier.testTag("custom_stage_process_pill").border(2.dp, Color.Black, RectangleShape)) {
                    Box(modifier = modifier.clickable(onClick = onClick)) { Text(text = label) }
                }
            }
        }

        val customPack = MioOriginalPack.copy(
            id = "test_document_flow_stage_pack",
            label = "Document Flow Hard Frame",
            description = "0dp sharp corners and document-flow no-bubble chat stage",
            suspensions = PreferenceSuspensions(suspendMessageBubble = true),
            tokens = MioOriginalPack.tokens.copy(
                shapes = sharpShapesFromOriginal(),
                motion = MioOriginalPack.tokens.motion.copy(paradigm = MotionParadigm.Instant),
            ),
            chatStageRenderer = documentFlowRenderer,
        )

        val userMsg = ChatMessage("u1", ChatRole.User, listOf(ChatMessagePart.Text("用户问题：验证主舞台插槽")))
        val assistantMsg = ChatMessage(
            id = "a1", role = ChatRole.Assistant,
            parts = listOf(
                ChatMessagePart.Thinking("先检查 5 个舞台插槽", createdAt = 1_000L, finishedAt = 2_000L),
                ChatMessagePart.Tool("read_file", "ok", toolCallId = "tc1"),
                ChatMessagePart.Text("助手正文：全部命中自定义文档流主舞台。"),
            ),
        )
        val messages = listOf(userMsg, assistantMsg)
        val preparedBodies = mapOf(
            "u1" to PreparedMessage.plain(userMsg, markdownEnabled = true, latexEnabled = false),
            "a1" to PreparedMessage.plain(assistantMsg, markdownEnabled = true, latexEnabled = false),
        )
        val preparedPages = MutableStateFlow(
            mapOf(
                "s-stage" to PreparedChatContent(
                    messages = messages,
                    versions = mapOf("u1" to listOf("u1"), "a1" to listOf("a1")),
                    bodies = preparedBodies, hasOlder = false, newerCount = 0,
                ),
            ),
        )

        compose.setContent {
            testDensity = LocalDensity.current
            MioTheme(styleKit = customPack, darkTheme = false) {
                Column(Modifier.fillMaxSize()) {
                    Box(Modifier.weight(1f).fillMaxWidth()) {
                        ChatScaffoldContent(
                            chrome = ChatChromeState(sessionId = "s-stage", hasMessages = true),
                            composer = ComposerBindings(modelName = "GPT-4o"),
                            displayConfig = MessageDisplayConfig(
                                assistantName = "Mio", markdownEnabled = true, latexEnabled = false,
                                avatarSurge = false, messageBubble = true,
                            ),
                            preparedPagesFlow = preparedPages,
                            onMenuClick = { menuClicks += 1 },
                            onNewChatClick = { newChatClicks += 1 },
                            onRegenerate = {}, onSwipeVersion = { _, _ -> }, onDeleteMessage = {},
                            onEditMessage = { _, _ -> }, onLoadPage = {},
                        )
                    }
                    Box(Modifier.height(140.dp).fillMaxWidth()) {
                        ChatDrawer(active = false, onSessionClick = {})
                    }
                    Box(Modifier.height(48.dp).fillMaxWidth().testTag("custom_composer_overlay_probe")) {
                        CompositionLocalProvider(LocalComposerSurfaceOverlay provides Modifier.drawWithContent { customOverlayDrawn = true; drawContent() }) {
                            documentFlowRenderer.ComposerChrome(null, false, 0f, Modifier, {}, { Text("probe") }, {})
                        }
                    }
                }
            }
        }
        compose.waitForIdle()

        // 1. 全部 5 个主舞台插槽必须命中自定义 chatStageRenderer（不得回落旧硬编码实现）
        compose.onNodeWithTag("custom_stage_topbar").assertIsDisplayed()
        compose.onNodeWithTag("custom_stage_msg_user").assertIsDisplayed()
        compose.onNodeWithTag("custom_stage_msg_assistant").assertIsDisplayed()
        compose.onAllNodesWithTag("custom_stage_composer")[0].assertIsDisplayed()
        compose.onNodeWithTag("custom_stage_drawer").assertIsDisplayed()
        compose.onNodeWithTag("custom_stage_process_pill").assertIsDisplayed()
        assertTrue("TopBar slot must be invoked", topBarHits > 0)
        assertTrue("ComposerChrome slot must be invoked", composerHits > 0)
        assertTrue("DrawerChrome slot must be invoked", drawerHits > 0)
        assertTrue("TurnProcessPill slot must be invoked", pillHits > 0)
        compose.onNodeWithTag("custom_composer_overlay_probe").captureToImage()
        assertFalse("Custom ComposerChrome must NOT consume LocalComposerSurfaceOverlay", customOverlayDrawn)
        assertTrue(
            "Custom ComposerChrome must NOT render mio_chat_composer_surface",
            compose.onAllNodesWithTag("mio_chat_composer_surface", useUnmergedTree = true).fetchSemanticsNodes().isEmpty(),
        )
        assertNotNull("TopBar must receive status bar topInsetHeight", observedTopInsetHeight)

        // 2. chatStageRenderer.topBarHeight 必须真实驱动列表首项 Y 位移（等待异步 Markdown 编译落地）
        compose.waitUntil(timeoutMillis = 5_000) {
            compose.onAllNodesWithText("用户问题：验证主舞台插槽").fetchSemanticsNodes().isNotEmpty()
        }
        val userTopAt48 = compose.onNodeWithText("用户问题：验证主舞台插槽").fetchSemanticsNode().boundsInRoot.top
        compose.runOnIdle { dynamicTopBarHeight = 120.dp }
        compose.waitForIdle()
        val userTopAt120 = compose.onNodeWithText("用户问题：验证主舞台插槽").fetchSemanticsNode().boundsInRoot.top
        val expectedShiftPx = with(testDensity) { 72.dp.toPx() }
        assertEquals(
            "Changing chatStageRenderer.topBarHeight (+72dp) must shift first list item down by +72dp",
            expectedShiftPx,
            userTopAt120 - userTopAt48,
            2f,
        )

        // 3. 文档流无气泡暂挂（suspendMessageBubble=true）与 0dp 直角形状必须传递至 MessageFrame
        assertTrue("User MessageFrame must be recorded", messageCalls.any { it.isUser })
        assertTrue("Assistant MessageFrame must be recorded", messageCalls.any { !it.isUser })
        assertTrue("suspendMessageBubble=true must pass surfaceVisible=false: $messageCalls", messageCalls.all { !it.surfaceVisible })
        val probeDensity = Density(1f)
        val probeSize = Size(200f, 100f)
        assertTrue(
            "0dp sharp pack must pass sharp 0dp outline to MessageFrame, got ${messageCalls.map { it.shape }}",
            messageCalls.all { isSharpRectOutline(it.shape, probeSize, probeDensity) },
        )

        // 4. 槽内原生交互（菜单按钮、新建聊天、输入框、流程胶囊点击前后 expanded false -> true 与底抽屉）保持 100% 可用
        assertEquals("TurnProcessPill expanded must be false before sheet opens", false, latestPillExpanded)
        compose.onNodeWithTag("mio_chat_menu").performClick()
        compose.onNodeWithTag("mio_chat_new").performClick()
        compose.onNodeWithTag("mio_chat_input").assertIsDisplayed()
        compose.onNodeWithTag(turnProcessPillTag("a1")).assertIsDisplayed().performClick()
        compose.waitForIdle()
        assertEquals(1, menuClicks)
        assertEquals(1, newChatClicks)
        assertEquals("TurnProcessPill expanded must flip to true after opening ProcessExecutionSheet", true, latestPillExpanded)
        compose.onNodeWithTag(ProcessExecutionSheetTag).assertIsDisplayed()
    }

    @Test
    fun t13_generatingIndicatorAndLoadOlderChipDelegateToControlRendererLoadingIndicator() {
        var loadingInvocations = 0
        val spyControls = object : DefaultControlRenderer() {
            @Composable
            override fun LoadingIndicator(modifier: Modifier, size: Dp, strokeWidth: Dp, color: Color) {
                SideEffect { loadingInvocations += 1 }
                Box(modifier = modifier.size(size)) {
                    Box(Modifier.size(size).testTag("custom_control_loading_indicator"))
                }
            }
        }
        val customPack = MioOriginalPack.copy(
            id = "test_loading_control_pack",
            label = "Custom Loading Pack",
            description = "Verifies GeneratingIndicator and LoadOlderChip route through MioLoadingIndicator",
            tokens = MioOriginalPack.tokens.copy(
                motion = MioOriginalPack.tokens.motion.copy(paradigm = MotionParadigm.Instant),
            ),
            controlRenderer = spyControls,
        )

        compose.setContent {
            MioTheme(styleKit = customPack, darkTheme = false) {
                Column(Modifier.width(360.dp)) {
                    GeneratingIndicator()
                    GeneratingIndicator(statusLabel = "正在压缩上下文…")
                    LoadOlderChip(visible = true)
                }
            }
        }
        compose.waitForIdle()

        val customSpinners = compose.onAllNodesWithTag("custom_control_loading_indicator").fetchSemanticsNodes()
        assertEquals("GeneratingIndicator (plain + status) and LoadOlderChip must hit controlRenderer.LoadingIndicator", 3, customSpinners.size)
        assertTrue("controlRenderer.LoadingIndicator must be invoked", loadingInvocations >= 3)
        assertEquals(2, compose.onAllNodesWithTag(GeneratingIndicatorTag).fetchSemanticsNodes().size)
        compose.onNodeWithText("正在压缩上下文…").assertIsDisplayed()

        // 源码防回流守卫：严禁聊天流残留硬编码 M3E ContainedLoadingIndicator
        val genFile = File("src/main/java/com/mine/mio/feature/chat/message/GeneratingIndicator.kt")
        val olderFile = File("src/main/java/com/mine/mio/feature/chat/message/LoadOlderChip.kt")
        assertTrue(genFile.exists() && olderFile.exists())
        assertFalse("GeneratingIndicator.kt 不得硬编码 M3E ContainedLoadingIndicator", genFile.readText().contains("ContainedLoadingIndicator"))
        assertFalse("LoadOlderChip.kt 不得硬编码 M3E ContainedLoadingIndicator", olderFile.readText().contains("ContainedLoadingIndicator"))
    }

    @Test
    fun t13_originalPackPreservesForwardListSeamlessLongSlicesAndNestedGlassCodeBlockGuard() {
        val haze = HazeState()
        val backdrop = StaticBlurredBackdropState().apply {
            updateBounds(Offset.Zero, IntSize(786, 1600))
            setPassthroughTint()
        }
        val sliceCalls = mutableListOf<MessageFrameCall>()
        var insideGlassObservedInBubble: Boolean? = null
        var nestedCodeBlockFillInBubble: SurfaceFill? = null

        val spyingStandardStage = object : DelegatingChatStageRenderer(StandardChatStageRenderer) {
            @Composable
            override fun MessageFrame(
                isUser: Boolean, openTop: Boolean, openBottom: Boolean, isSliced: Boolean,
                surfaceVisible: Boolean, hazeState: HazeState?, shape: Shape, modifier: Modifier,
                content: @Composable () -> Unit,
            ) {
                SideEffect {
                    sliceCalls += MessageFrameCall(isUser, openTop, openBottom, isSliced, surfaceVisible, shape)
                }
                StandardChatStageRenderer.MessageFrame(
                    isUser, openTop, openBottom, isSliced, surfaceVisible, hazeState, shape, modifier,
                ) {
                    if (!isUser && insideGlassObservedInBubble == null) {
                        val inside = LocalInsideGlassSurface.current
                        val codeStyle = LocalSurfaceEngine.current.surface(SurfaceSlot.CodeBlock, hazeState)
                        SideEffect {
                            insideGlassObservedInBubble = inside
                            nestedCodeBlockFillInBubble = codeStyle.fill
                        }
                    }
                    content()
                }
            }
        }
        val originalWithSpy = MioOriginalPack.copy(chatStageRenderer = spyingStandardStage)

        val longMarkdown = buildString {
            appendLine("# 长文切片与嵌套代码块验证")
            appendLine()
            appendLine("```kotlin")
            appendLine("fun checkNestedGlassGuard(): Boolean = true")
            appendLine("```")
            appendLine()
            for (i in 1..28) {
                appendLine("第 $i 段长文内容：用于触发原生 LazyColumn 扁平切片，确保上下切片 openTop/openBottom 无缝拼接且保持毛玻璃气泡内部代码块降级为实底不二次模糊。")
                appendLine()
            }
            appendLine("尾段结论：全部不变量保持完好。")
        }
        val userMsg = ChatMessage("u-glass", ChatRole.User, listOf(ChatMessagePart.Text("请输出长文与代码")))
        val assistantMsg = ChatMessage("a-glass", ChatRole.Assistant, listOf(ChatMessagePart.Text(longMarkdown)))
        val messages = listOf(userMsg, assistantMsg)
        val prepared = mapOf(
            "u-glass" to PreparedMessage.plain(userMsg, markdownEnabled = true, latexEnabled = false),
            "a-glass" to PreparedMessage.plain(assistantMsg, markdownEnabled = true, latexEnabled = false),
        )
        val topAnchorStore = ChatStageTestHarness.singleAnchorStore("s-original-glass", "u-glass")
        val config = MessageDisplayConfig(
            hazeState = haze, assistantName = "Mio助手",
            markdownEnabled = true, latexEnabled = false, avatarSurge = false, messageBubble = true,
        )

        compose.setContent {
            MioTheme(styleKit = originalWithSpy, darkTheme = false, allowGlass = true) {
                CompositionLocalProvider(LocalStaticBlurredBackdrop provides backdrop) {
                    Box(Modifier.width(393.dp).height(1600.dp)) {
                        MessageList(
                            messages = messages, preparedMessages = prepared, config = config,
                            innerPadding = PaddingValues(bottom = 48.dp),
                            sessionId = "s-original-glass", savedScroll = topAnchorStore,
                        )
                    }
                }
            }
        }
        compose.waitForIdle()

        // 1. 长文切片命中 MessageFrame 并透传 openTop/openBottom/isSliced 无缝标志
        val assistantSlices = sliceCalls.filter { !it.isUser }
        assertTrue("Long Markdown must invoke MessageFrame across multiple slices, got ${assistantSlices.size}", assistantSlices.size >= 2)
        assertTrue("First visible slice must have openTop=false, openBottom=true, isSliced=true", assistantSlices.any { !it.openTop && it.openBottom && it.isSliced })
        assertTrue("Subsequent slice must have openTop=true, isSliced=true", assistantSlices.any { it.openTop && it.isSliced })
        assertTrue("Original pack with messageBubble=true must pass surfaceVisible=true", assistantSlices.all { it.surfaceVisible })

        // 2. 毛玻璃气泡内部必须提供 LocalInsideGlassSurface=true，使嵌套代码块降级 Solid 禁止二次模糊
        assertEquals("Glass MessageFrame MUST provide LocalInsideGlassSurface=true", true, insideGlassObservedInBubble)
        val downgraded = nestedCodeBlockFillInBubble as? SurfaceFill.Solid
        assertNotNull("CodeBlock inside glass MessageFrame must downgrade to Solid, got $nestedCodeBlockFillInBubble", downgraded)

        // 3. H20 正向列表硬红线：用户消息在助手消息上方 + 源码零 reverseLayout = true
        compose.waitUntil(timeoutMillis = 5_000) {
            compose.onAllNodesWithText("请输出长文与代码").fetchSemanticsNodes().isNotEmpty() &&
                compose.onAllNodesWithText("长文切片与嵌套代码块验证", substring = true).fetchSemanticsNodes().isNotEmpty()
        }
        val userTop = compose.onNodeWithText("请输出长文与代码").fetchSemanticsNode().boundsInRoot.top
        val assistantTop = compose.onNodeWithText("长文切片与嵌套代码块验证", substring = true).fetchSemanticsNode().boundsInRoot.top
        assertTrue("Forward list must place user ($userTop) above assistant ($assistantTop)", userTop < assistantTop)
        compose.onNodeWithTag(ChatMessageListTestTag).assertIsDisplayed()
        val listBodyFile = File("src/main/java/com/mine/mio/feature/chat/message/MessageListBody.kt")
        assertTrue(listBodyFile.exists())
        assertFalse("H20: MessageListBody.kt 严禁 reverseLayout = true", listBodyFile.readText().contains("reverseLayout = true"))
    }

    @Test
    fun t13_chatTurnPresentationConsumesStylePackBubbleShapeAndCornerCurve() {
        // 1. chatBubbleShape 必须真实消费 cornerCurve（不得再用 @Suppress("UNUSED_PARAMETER") 丢弃）
        val squircle = chatBubbleShape(isUser = true, position = BubbleGroupPosition.Solo, cornerCurve = CornerCurve.Squircle)
        assertTrue("Squircle cornerCurve must return ContinuousRoundedCornerShape, got ${squircle::class.simpleName}", squircle is ContinuousRoundedCornerShape)
        val circular = chatBubbleShape(isUser = false, position = BubbleGroupPosition.Solo, cornerCurve = CornerCurve.Circular)
        assertTrue("Circular cornerCurve must remain RoundedCornerShape, got ${circular::class.simpleName}", circular is RoundedCornerShape)

        // 2. 0dp 直角风格包（仅配 StyleShapeTokens.bubble = RectangleShape）下产出 0dp 直角；液态玻璃下产出超椭圆
        val sharpShapesSeen = mutableListOf<Shape>()
        val sharpPack = MioOriginalPack.copy(
            id = "test_zero_corner_bubble_pack",
            label = "Zero Corner Bubble Pack",
            description = "RectangleShape bubble token",
            tokens = MioOriginalPack.tokens.copy(shapes = sharpShapesFromOriginal()),
            surfaceCompiler = { palette, isDark, tuning, allowGlass ->
                val base = MioOriginalPack.surfaceCompiler(palette, isDark, tuning, allowGlass)
                val spec = SurfaceSpec(
                    fill = FillSpec.Solid(ColorSpec.Absolute(0xFFFFFFFF)),
                    stroke = StrokeSpec(widthDp = 2f, color = ColorSpec.Absolute(0xFF000000)),
                    customModifier = { s -> sharpShapesSeen += s; this },
                )
                val pack = SurfaceSpecPack(SurfaceSlot.entries.associateWith { spec })
                CompiledSurfacePack(pack, pack, base.semantics.copy(supportsGlass = false))
            },
        )
        val liquidShapesSeen = mutableListOf<Shape>()
        val liquidSpyPack = LiquidGlassPack.copy(
            chatStageRenderer = object : DelegatingChatStageRenderer(StandardChatStageRenderer) {
                @Composable
                override fun MessageFrame(
                    isUser: Boolean, openTop: Boolean, openBottom: Boolean, isSliced: Boolean,
                    surfaceVisible: Boolean, hazeState: HazeState?, shape: Shape, modifier: Modifier,
                    content: @Composable () -> Unit,
                ) {
                    SideEffect { liquidShapesSeen += shape }
                    StandardChatStageRenderer.MessageFrame(
                        isUser, openTop, openBottom, isSliced, surfaceVisible, hazeState, shape, modifier, content,
                    )
                }
            },
        )

        compose.setContent {
            Column(Modifier.width(360.dp)) {
                MioTheme(styleKit = sharpPack, darkTheme = false) {
                    UserBodyBubble("0dp 直角用户消息", MessageDisplayConfig(markdownEnabled = false, latexEnabled = false))
                }
                MioTheme(styleKit = liquidSpyPack, darkTheme = false) {
                    UserBodyBubble("超椭圆液态玻璃用户消息", MessageDisplayConfig(markdownEnabled = false, latexEnabled = false))
                }
            }
        }
        compose.waitForIdle()

        val probeDensity = Density(1f)
        val probeSize = Size(200f, 100f)
        assertTrue("0dp sharp bubble pack must apply surface with bubble shape", sharpShapesSeen.isNotEmpty())
        assertTrue(
            "0dp sharp StylePack must produce sharp 0dp bubble outline, got $sharpShapesSeen",
            sharpShapesSeen.all { isSharpRectOutline(it, probeSize, probeDensity) },
        )
        assertTrue("LiquidGlass pack must invoke MessageFrame", liquidShapesSeen.isNotEmpty())
        assertTrue(
            "LiquidGlass (Squircle) must pass ContinuousRoundedCornerShape to MessageFrame, got $liquidShapesSeen",
            liquidShapesSeen.all { it is ContinuousRoundedCornerShape },
        )
    }

    @Test
    fun t13_composerBarOuterBoxPreservesImeFocusEvenWhenCustomChromeDropsModifier() {
        var observedFocused: Boolean? = null
        val modifierDroppingPack = MioOriginalPack.copy(
            id = "test_composer_drop_modifier_pack",
            label = "Modifier Dropping Composer Pack",
            description = "Intentionally drops Modifier in ComposerChrome to prove ComposerBar outer Box holds IME focus guard",
            chatStageRenderer = object : DelegatingChatStageRenderer(StandardChatStageRenderer) {
                @Composable
                override fun ComposerChrome(
                    hazeState: HazeState?, hasFocusedInput: Boolean, imeProgress: Float, modifier: Modifier,
                    attachmentsSlot: @Composable () -> Unit,
                    inputSlot: @Composable () -> Unit,
                    bottomRowSlot: @Composable () -> Unit,
                ) {
                    SideEffect { observedFocused = hasFocusedInput }
                    // 故意忽略外部传入的 modifier，验证 ComposerBar 外层 Box(chromeModifier) 仍保住 onFocusChanged 焦点监听
                    Column(Modifier.fillMaxWidth()) {
                        attachmentsSlot(); inputSlot(); bottomRowSlot()
                    }
                }
            },
        )

        compose.setContent {
            MioTheme(styleKit = modifierDroppingPack, darkTheme = false) {
                ComposerBar(draft = "", bindings = ComposerBindings(modelName = "GPT-4o"))
            }
        }
        compose.waitForIdle()
        assertEquals("hasFocusedInput must start false", false, observedFocused)

        compose.onNodeWithTag("mio_chat_input").performTextInput("focus")
        compose.waitForIdle()
        assertEquals(
            "ComposerBar outer Box must keep onFocusChanged active even if custom ComposerChrome drops modifier",
            true,
            observedFocused,
        )
    }

    @Test
    fun t13_preserveInnerContentSurfacesWhenBubbleSuspendedControlsCodeBlockSurface() {
        val paintedSlots = linkedSetOf<SurfaceSlot>()
        val outerFrameVisibleCalls = mutableListOf<Boolean>()
        var preserveInner by mutableStateOf(true)
        var userBubblePref by mutableStateOf(true)
        val codeMsg = ChatMessage("a-code-inner", ChatRole.Assistant, listOf(ChatMessagePart.Text("```kotlin\nval keptBorder = true\n```")))
        val prepared = mapOf("a-code-inner" to PreparedMessage.plain(codeMsg, markdownEnabled = true, latexEnabled = false))
        val anchor = ChatStageTestHarness.singleAnchorStore("s-inner-surface", "a-code-inner")
        var lastProjectedConfig: MessageDisplayConfig? = null

        compose.setContent {
            val renderer = object : DelegatingChatStageRenderer(StandardChatStageRenderer) {
                override val preserveInnerContentSurfacesWhenBubbleSuspended: Boolean get() = preserveInner
                @Composable
                override fun MessageFrame(
                    isUser: Boolean, openTop: Boolean, openBottom: Boolean, isSliced: Boolean,
                    surfaceVisible: Boolean, hazeState: HazeState?, shape: Shape, modifier: Modifier,
                    content: @Composable () -> Unit,
                ) {
                    SideEffect { outerFrameVisibleCalls += surfaceVisible }
                    Box(modifier.fillMaxWidth().border(2.dp, Color.Black, RectangleShape)) { content() }
                }
            }
            val pack = MioOriginalPack.copy(
                id = "test_inner_surface_${preserveInner}_$userBubblePref",
                label = "Inner Surface Spy",
                description = "Verifies preserveInnerContentSurfacesWhenBubbleSuspended",
                suspensions = PreferenceSuspensions(suspendMessageBubble = true),
                chatStageRenderer = renderer,
                surfaceCompiler = { palette, isDark, tuning, allowGlass ->
                    val base = MioOriginalPack.surfaceCompiler(palette, isDark, tuning, allowGlass)
                    val specs = SurfaceSpecPack(
                        SurfaceSlot.entries.associateWith { slot ->
                            SurfaceSpec(
                                fill = FillSpec.Solid(ColorSpec.Absolute(0xFFF0F0F0)),
                                stroke = StrokeSpec(widthDp = 2f, color = ColorSpec.Absolute(0xFF000000)),
                                customModifier = { paintedSlots += slot; this },
                            )
                        },
                    )
                    CompiledSurfacePack(specs, specs, base.semantics.copy(supportsGlass = false))
                },
            )
            MioTheme(styleKit = pack, darkTheme = false) {
                // 严格走真实 ChatScreen.kt 生产投影链：applyEffectivePreferences 会把 messageBubble 投影为 false，
                // 但必须保留 userMessageBubblePreference 让自绘硬框舞台继续绘制已编译 CodeBlock 表面
                val projected = applyEffectivePreferences(
                    MessageDisplayConfig(assistantName = "Mio", markdownEnabled = true, latexEnabled = false, avatarSurge = false, messageBubble = userBubblePref),
                    LocalEffectiveEffectPreferences.current,
                )
                SideEffect { lastProjectedConfig = projected }
                Box(Modifier.width(393.dp).height(480.dp)) {
                    MessageList(
                        messages = listOf(codeMsg),
                        preparedMessages = prepared,
                        config = projected,
                        innerPadding = PaddingValues(bottom = 16.dp),
                        sessionId = "s-inner-surface",
                        savedScroll = anchor,
                    )
                }
            }
        }
        compose.waitForIdle()
        compose.waitUntil(timeoutMillis = 5_000) {
            compose.onAllNodesWithText("val keptBorder = true", substring = true).fetchSemanticsNodes().isNotEmpty()
        }

        assertEquals("applyEffectivePreferences must project messageBubble=false", false, lastProjectedConfig?.messageBubble)
        assertEquals("applyEffectivePreferences must preserve userMessageBubblePreference=true", true, lastProjectedConfig?.userMessageBubblePreference)
        assertTrue("Outer MessageFrame must receive surfaceVisible=false", outerFrameVisibleCalls.all { !it })
        assertTrue("preserveInner=true must keep compiled CodeBlock surface after applyEffectivePreferences, got $paintedSlots", SurfaceSlot.CodeBlock in paintedSlots)

        paintedSlots.clear()
        compose.runOnIdle { preserveInner = false }
        compose.waitForIdle()
        assertFalse("preserveInner=false must untint CodeBlock, got $paintedSlots", SurfaceSlot.CodeBlock in paintedSlots)

        paintedSlots.clear()
        compose.runOnIdle { preserveInner = true; userBubblePref = false }
        compose.waitForIdle()
        assertEquals("userBubblePref=false must propagate userMessageBubblePreference=false", false, lastProjectedConfig?.userMessageBubblePreference)
        assertFalse("userBubblePref=false must still untint CodeBlock, got $paintedSlots", SurfaceSlot.CodeBlock in paintedSlots)
    }

    @Test
    fun t13_originalPackMessageFramePreBlurredImageExercisesIsolatedBackdropLayoutAndNestedGlassGuard() {
        val haze = HazeState()
        val baked = Bitmap.createBitmap(64, 64, Bitmap.Config.ARGB_8888).apply {
            eraseColor(AndroidColor.rgb(40, 100, 210))
        }.asImageBitmap()
        val backdrop = StaticBlurredBackdropState().apply {
            updateBounds(Offset.Zero, IntSize(786, 1600))
            setPreBlurredImage(baked, Color.DarkGray)
        }
        assertEquals(StaticBackdropMode.PreBlurredImage, backdrop.mode)
        assertNotNull(backdrop.blurredBitmap)

        var insideGlassInLayoutBranch: Boolean? = null
        var nestedCodeBlockFill: SurfaceFill? = null
        val spyingOriginal = MioOriginalPack.copy(
            chatStageRenderer = object : DelegatingChatStageRenderer(StandardChatStageRenderer) {
                @Composable
                override fun MessageFrame(
                    isUser: Boolean, openTop: Boolean, openBottom: Boolean, isSliced: Boolean,
                    surfaceVisible: Boolean, hazeState: HazeState?, shape: Shape, modifier: Modifier,
                    content: @Composable () -> Unit,
                ) {
                    StandardChatStageRenderer.MessageFrame(isUser, openTop, openBottom, isSliced, surfaceVisible, hazeState, shape, modifier) {
                        val inside = LocalInsideGlassSurface.current
                        val codeStyle = LocalSurfaceEngine.current.surface(SurfaceSlot.CodeBlock, hazeState)
                        SideEffect { insideGlassInLayoutBranch = inside; nestedCodeBlockFill = codeStyle.fill }
                        content()
                    }
                }
            },
        )
        val msg = ChatMessage("a-preblur", ChatRole.Assistant, listOf(ChatMessagePart.Text("PreBlurred 正文\n\n```kotlin\nval isolated = true\n```")))
        val prepared = mapOf("a-preblur" to PreparedMessage.plain(msg, markdownEnabled = true, latexEnabled = false))
        val anchor = ChatStageTestHarness.singleAnchorStore("s-preblur", "a-preblur")

        compose.setContent {
            MioTheme(styleKit = spyingOriginal, darkTheme = false, allowGlass = true) {
                CompositionLocalProvider(LocalStaticBlurredBackdrop provides backdrop) {
                    Box(Modifier.width(393.dp).height(640.dp)) {
                        MessageList(
                            messages = listOf(msg),
                            preparedMessages = prepared,
                            config = MessageDisplayConfig(hazeState = haze, assistantName = "Mio", markdownEnabled = true, latexEnabled = false, avatarSurge = false, messageBubble = true),
                            innerPadding = PaddingValues(bottom = 16.dp),
                            sessionId = "s-preblur",
                            savedScroll = anchor,
                        )
                    }
                }
            }
        }
        compose.waitForIdle()
        compose.waitUntil(timeoutMillis = 5_000) {
            compose.onAllNodesWithText("PreBlurred 正文", substring = true).fetchSemanticsNodes().isNotEmpty()
        }

        assertEquals("PreBlurredImage isolateBackdropLayer=true Layout branch must set LocalInsideGlassSurface=true", true, insideGlassInLayoutBranch)
        assertTrue("Nested CodeBlock inside PreBlurredImage GlassSurface must downgrade to Solid", nestedCodeBlockFill is SurfaceFill.Solid)
        compose.onNodeWithText("PreBlurred 正文", substring = true).assertIsDisplayed()
    }

    private fun sharpShapesFromOriginal(): StyleShapeTokens = with(MioOriginalPack.shapes) {
        StyleShapeTokens.fromGeometry(
            xsCorner, smallCorner, mediumCorner, largeCorner, groupOuterCorner, groupInnerCorner,
            groupItemSpacing, bubbleTailCorner, cornerCurve,
            container = RectangleShape, control = RectangleShape, pill = RectangleShape,
            avatar = RectangleShape, bubble = RectangleShape, overlay = RectangleShape,
        )
    }

    private fun isSharpRectOutline(shape: Shape, size: Size, density: Density): Boolean =
        when (val outline = shape.createOutline(size, LayoutDirection.Ltr, density)) {
            is Outline.Rectangle -> true
            is Outline.Rounded -> {
                val r = outline.roundRect
                r.topLeftCornerRadius.x <= 0.01f && r.topRightCornerRadius.x <= 0.01f &&
                    r.bottomRightCornerRadius.x <= 0.01f && r.bottomLeftCornerRadius.x <= 0.01f
            }
            is Outline.Generic -> false
        }
}

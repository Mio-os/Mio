package com.mine.mio.feature.chat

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
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Outline
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.assertIsDisplayed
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
import com.mine.mio.core.designsystem.theme.style.LocalComposerSupportsPillCutout
import com.mine.mio.core.designsystem.theme.style.LocalInsideGlassSurface
import com.mine.mio.core.designsystem.theme.style.LocalStaticBlurredBackdrop
import com.mine.mio.core.designsystem.theme.style.LocalSurfaceEngine
import com.mine.mio.core.designsystem.theme.style.MotionParadigm
import com.mine.mio.core.designsystem.theme.style.PreferenceSuspensions
import com.mine.mio.core.designsystem.theme.style.StandardChatStageRenderer
import com.mine.mio.core.designsystem.theme.style.StaticBlurredBackdropState
import com.mine.mio.core.designsystem.theme.style.StrokeSpec
import com.mine.mio.core.designsystem.theme.style.StyleMotionTokens
import com.mine.mio.core.designsystem.theme.style.StylePack
import com.mine.mio.core.designsystem.theme.style.StylePackRegistry
import com.mine.mio.core.designsystem.theme.style.StylePackTokens
import com.mine.mio.core.designsystem.theme.style.StyleShapeTokens
import com.mine.mio.core.designsystem.theme.style.SurfaceFill
import com.mine.mio.core.designsystem.theme.style.SurfaceSlot
import com.mine.mio.core.designsystem.theme.style.SurfaceSpec
import com.mine.mio.core.designsystem.theme.style.SurfaceSpecPack
import com.mine.mio.core.domain.ChatSelection
import com.mine.mio.core.domain.api.MioAgentPorts
import com.mine.mio.core.domain.api.MioApi
import com.mine.mio.core.domain.api.MioAssetPorts
import com.mine.mio.core.domain.api.MioAutomationPorts
import com.mine.mio.core.domain.api.MioChatPorts
import com.mine.mio.core.domain.api.MioDomainToolPorts
import com.mine.mio.core.domain.api.MioMediaPorts
import com.mine.mio.core.domain.api.MioSystemPorts
import com.mine.mio.core.domain.repository.AssistantRepository
import com.mine.mio.core.domain.repository.AttachmentRepository
import com.mine.mio.core.domain.repository.ConfigRepository
import com.mine.mio.core.domain.repository.DaylightRepository
import com.mine.mio.core.domain.repository.MediaRepository
import com.mine.mio.core.domain.repository.MemoryRepository
import com.mine.mio.core.domain.repository.PresetRepository
import com.mine.mio.core.domain.repository.SelectionStore
import com.mine.mio.core.domain.repository.SessionRepository
import com.mine.mio.core.domain.repository.WorkEnvRepository
import com.mine.mio.core.domain.repository.WorkspaceRepository
import com.mine.mio.core.domain.session.AgentPresentation
import com.mine.mio.core.domain.tool.BackgroundJobCenter
import com.mine.mio.core.domain.tool.BackgroundJobSnapshot
import com.mine.mio.core.model.Assistant
import com.mine.mio.core.model.ChatMessage
import com.mine.mio.core.model.ChatMessagePart
import com.mine.mio.core.model.ChatRole
import com.mine.mio.core.model.ChatSession
import com.mine.mio.core.model.DaylightSchedule
import com.mine.mio.core.model.StartupSnapshot
import com.mine.mio.core.model.TavernPreset
import com.mine.mio.core.model.Workspace
import com.mine.mio.feature.chat.background.BackgroundCenterViewModel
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
import com.mine.mio.feature.chat.viewstate.ChatViewStateStore
import com.mine.mio.feature.chat.viewstate.SavedScroll
import com.mine.mio.feature.chat.viewstate.SavedScrollStore
import dev.chrisbanes.haze.HazeState
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.flowOf
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.koin.android.ext.koin.androidContext
import org.koin.core.context.startKoin
import org.koin.core.context.stopKoin
import org.koin.core.module.dsl.viewModel
import org.koin.dsl.module
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.io.File
import java.lang.reflect.Proxy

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
    fun t13_customDocumentFlowChatStagePackInterceptsAllFiveStageSlots() {
        val messageCalls = mutableListOf<MessageFrameCall>()
        var topBarHits = 0
        var composerHits = 0
        var drawerHits = 0
        var pillHits = 0
        var menuClicks = 0
        var newChatClicks = 0
        var latestPillExpanded: Boolean? = null
        var cutoutInsideCustomComposer: Boolean? = null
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
                val cutout = LocalComposerSupportsPillCutout.current
                SideEffect {
                    composerHits += 1
                    cutoutInsideCustomComposer = cutout
                }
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

        val sharpShapes = StyleShapeTokens(
            container = RectangleShape, control = RectangleShape, pill = RectangleShape,
            avatar = RectangleShape, bubble = RectangleShape, overlay = RectangleShape,
        )
        val customPack = StylePack(
            id = "test_document_flow_stage_pack",
            label = "Document Flow Hard Frame",
            description = "0dp sharp corners and document-flow no-bubble chat stage",
            suspensions = PreferenceSuspensions(suspendMessageBubble = true),
            tokens = StylePackTokens(shapes = sharpShapes, motion = StyleMotionTokens(paradigm = MotionParadigm.Instant)),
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
                }
            }
        }
        compose.waitForIdle()

        // 1. 全部 5 个主舞台插槽必须命中自定义 chatStageRenderer（不得回落旧硬编码实现）
        compose.onNodeWithTag("custom_stage_topbar").assertIsDisplayed()
        compose.onNodeWithTag("custom_stage_msg_user").assertIsDisplayed()
        compose.onNodeWithTag("custom_stage_msg_assistant").assertIsDisplayed()
        compose.onNodeWithTag("custom_stage_composer").assertIsDisplayed()
        compose.onNodeWithTag("custom_stage_drawer").assertIsDisplayed()
        compose.onNodeWithTag("custom_stage_process_pill").assertIsDisplayed()
        assertTrue("TopBar slot must be invoked", topBarHits > 0)
        assertTrue("ComposerChrome slot must be invoked", composerHits > 0)
        assertTrue("DrawerChrome slot must be invoked", drawerHits > 0)
        assertTrue("TurnProcessPill slot must be invoked", pillHits > 0)
        assertEquals("Custom ComposerChrome must NOT enable pill cutout (BlendMode.Clear)", false, cutoutInsideCustomComposer)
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
        val customPack = StylePack(
            id = "test_loading_control_pack",
            label = "Custom Loading Pack",
            description = "Verifies GeneratingIndicator and LoadOlderChip route through MioLoadingIndicator",
            tokens = StylePackTokens(motion = StyleMotionTokens(paradigm = MotionParadigm.Instant)),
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
        val originalWithSpy = StylePackRegistry.Original.copy(chatStageRenderer = spyingStandardStage)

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
        val topAnchorStore = object : SavedScrollStore {
            private val data = mutableMapOf("s-original-glass" to SavedScroll(anchorId = "u-glass", offset = 0))
            override fun get(sessionId: String): SavedScroll? = data[sessionId]
            override fun set(sessionId: String, value: SavedScroll) { data[sessionId] = value }
            override fun remove(sessionId: String) { data.remove(sessionId) }
        }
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
        val sharpPack = StylePack(
            id = "test_zero_corner_bubble_pack",
            label = "Zero Corner Bubble Pack",
            description = "RectangleShape bubble token",
            tokens = StylePackTokens(
                shapes = StyleShapeTokens(
                    container = RectangleShape, control = RectangleShape, pill = RectangleShape,
                    avatar = RectangleShape, bubble = RectangleShape, overlay = RectangleShape,
                ),
            ),
            surfaceCompiler = { _, _, _, _ ->
                val spec = SurfaceSpec(
                    fill = FillSpec.Solid(ColorSpec.Absolute(0xFFFFFFFF)),
                    stroke = StrokeSpec(widthDp = 2f, color = ColorSpec.Absolute(0xFF000000)),
                    customModifier = { s -> sharpShapesSeen += s; this },
                )
                val pack = SurfaceSpecPack(SurfaceSlot.entries.associateWith { spec })
                CompiledSurfacePack(pack, pack, CompiledSurfaceSemantics(supportsGlass = false))
            },
        )
        val liquidShapesSeen = mutableListOf<Shape>()
        val liquidSpyPack = StylePackRegistry.LiquidGlass.copy(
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
        val modifierDroppingPack = StylePack(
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

internal object ChatStageTestHarness {
    fun start() {
        stopKoin()
        val app = RuntimeEnvironment.getApplication()
        val sessionRepo = FakeSessionRepo()
        val workspaceRepo = FakeWorkspaceRepo()
        val presetRepo = FakePresetRepo()
        val assistantRepo = FakeAssistantRepo()
        val daylightRepo = FakeDaylightRepo()
        val jobCenter = FakeJobCenter()
        val presentation = FakePresentation()
        val selection = ChatSelection(FakeSelectionStore(), sessionRepo)
        val viewState = ChatViewStateStore(app)
        val deletion = SessionDeletionPort { _ -> }
        val api = buildFakeApi(sessionRepo, workspaceRepo, presetRepo, assistantRepo, jobCenter, presentation)
        startKoin {
            androidContext(app)
            modules(
                module {
                    single<ChatSelection> { selection }
                    single<MioApi> { api }
                    viewModel { BackgroundCenterViewModel(selection, sessionRepo, jobCenter, presentation, deletion) }
                    viewModel {
                        ChatDrawerViewModel(
                            selection = selection, sessionRepo = sessionRepo, workspaceRepo = workspaceRepo,
                            workEnvRepo = unused<WorkEnvRepository>(), assistantRepo = assistantRepo,
                            memoryRepo = unused<MemoryRepository>(), viewState = viewState,
                            sessionDeletion = deletion, daylightRepo = daylightRepo, configRepo = unused<ConfigRepository>(),
                        )
                    }
                },
            )
        }
    }

    fun stop() {
        stopKoin()
    }

    private class FakeSelectionStore : SelectionStore {
        private val model = MutableStateFlow("m1")
        private val assistant = MutableStateFlow("asst-1")
        private val session = MutableStateFlow("s-stage")
        override val modelId: Flow<String> = model
        override val assistantId: Flow<String> = assistant
        override val sessionId: Flow<String> = session
        override suspend fun setModelId(id: String) { model.value = id }
        override suspend fun setAssistantId(id: String) { assistant.value = id }
        override suspend fun setSessionId(id: String) { session.value = id }
        override suspend fun setAssistantAndSession(assistantId: String, sessionId: String) {
            assistant.value = assistantId; session.value = sessionId
        }
        override fun startupSnapshot(): StartupSnapshot =
            StartupSnapshot(model.value, assistant.value, session.value, restoreLastSession = true)
        override fun syncStartupMirror(snapshot: StartupSnapshot) = Unit
    }

    private class FakeSessionRepo : SessionRepository by unused() {
        private val sessions = MutableStateFlow<List<ChatSession>>(emptyList())
        override fun observeMainSessions(): Flow<List<ChatSession>> = sessions
        override fun observeChildren(parentSessionId: String): Flow<List<ChatSession>> = flowOf(emptyList())
        override suspend fun getById(id: String): ChatSession? = null
    }

    private class FakeWorkspaceRepo : WorkspaceRepository by unused() {
        override val workspaces: Flow<List<Workspace>> = MutableStateFlow(emptyList())
    }

    private class FakePresetRepo : PresetRepository by unused() {
        override val presets: Flow<List<TavernPreset>> = MutableStateFlow(emptyList())
    }

    private class FakeAssistantRepo : AssistantRepository by unused() {
        override val assistants: Flow<List<Assistant>> = MutableStateFlow(emptyList())
    }

    private class FakeDaylightRepo : DaylightRepository by unused() {
        override val schedule: StateFlow<DaylightSchedule> = MutableStateFlow(DaylightSchedule())
    }

    private class FakeJobCenter : BackgroundJobCenter by unused() {
        override val jobs: StateFlow<List<BackgroundJobSnapshot>> = MutableStateFlow(emptyList())
    }

    private class FakePresentation : AgentPresentation by unused() {
        override fun running(sessionId: String): StateFlow<Boolean> = MutableStateFlow(false)
    }

    private fun buildFakeApi(
        sessionRepo: SessionRepository,
        workspaceRepo: WorkspaceRepository,
        presetRepo: PresetRepository,
        assistantRepo: AssistantRepository,
        jobCenter: BackgroundJobCenter,
        presentation: AgentPresentation,
    ): MioApi = object : MioApi {
        override val nodeId: String = "local"
        override val isRemote: Boolean = false
        override val chat = MioChatPorts(
            unused(), unused(), assistantRepo, sessionRepo, unused(),
            unused(), unused(), unused(), unused(), unused(),
        )
        override val agent = MioAgentPorts(
            unused(), unused(), unused(), presentation, unused(),
            unused(), unused(), unused(), jobCenter,
        )
        override val assets = MioAssetPorts(
            unused(), workspaceRepo, unused(), unused(), unused(),
            unused(), presetRepo, unused(), unused(), unused(), unused<AttachmentRepository>(), unused(),
        )
        override val automation: MioAutomationPorts get() = error("unused")
        override val tools: MioDomainToolPorts get() = error("unused")
        override val media = MioMediaPorts(
            unused<MediaRepository>(), unused(), unused(), unused(), unused(), unused(),
            unused(), unused(), unused(), unused(), unused(), unused(), unused(),
        )
        override val system: MioSystemPorts get() = error("unused")
    }

    private inline fun <reified T> unused(): T =
        Proxy.newProxyInstance(T::class.java.classLoader, arrayOf(T::class.java)) { _, method, _ ->
            error("Unexpected " + T::class.simpleName + "." + method.name)
        } as T
}

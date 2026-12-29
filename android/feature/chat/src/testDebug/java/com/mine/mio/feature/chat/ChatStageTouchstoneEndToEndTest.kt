package com.mine.mio.feature.chat

import android.content.Context
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CutCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ButtonColors
import androidx.compose.material3.CheckboxColors
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RadioButtonColors
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Outline
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ApplicationProvider
import com.mine.mio.core.designsystem.component.LocalNavForeground
import com.mine.mio.core.designsystem.theme.CodeHighlightColors
import com.mine.mio.core.designsystem.theme.JetBrainsMono
import com.mine.mio.core.designsystem.theme.LocalBodyFonts
import com.mine.mio.core.designsystem.theme.MioTheme
import com.mine.mio.core.designsystem.theme.ProvideMioStyleHost
import com.mine.mio.core.designsystem.theme.codeHighlightColors
import com.mine.mio.core.designsystem.theme.style.CompiledSurfacePack
import com.mine.mio.core.designsystem.theme.style.DefaultControlRenderer
import com.mine.mio.core.designsystem.theme.style.LocalMioStyleKit
import com.mine.mio.core.designsystem.theme.style.LocalSurfaceEngine
import com.mine.mio.core.designsystem.theme.style.MioControlRenderer
import com.mine.mio.core.designsystem.theme.style.StylePack
import com.mine.mio.core.designsystem.theme.style.StylePackRegistry
import com.mine.mio.core.designsystem.theme.style.StyleShapeTokens
import com.mine.mio.core.designsystem.theme.style.SurfaceFill
import com.mine.mio.core.designsystem.theme.style.SurfaceSlot
import com.mine.mio.core.designsystem.theme.style.SurfaceSpecPack
import com.mine.mio.core.designsystem.theme.style.SurfaceStyle
import com.mine.mio.core.designsystem.theme.style.mioCodeFontFamily
import com.mine.mio.core.designsystem.theme.style.packs.debug.DebugStylePackController
import com.mine.mio.core.designsystem.theme.style.packs.debug.DevBrutalistPack
import com.mine.mio.core.designsystem.theme.style.packs.debug.DevEinkPack
import com.mine.mio.core.designsystem.theme.style.packs.original.MioOriginalPack
import com.mine.mio.core.domain.repository.McpServerRepository
import com.mine.mio.core.domain.tool.McpConnectionState
import com.mine.mio.core.domain.tool.McpToolRegistry
import com.mine.mio.core.domain.tool.Tool
import com.mine.mio.core.model.ChatMessage
import com.mine.mio.core.model.ChatMessagePart
import com.mine.mio.core.model.ChatRole
import com.mine.mio.core.model.ColorMode
import com.mine.mio.core.model.EffectSettings
import com.mine.mio.core.model.McpServer
import com.mine.mio.core.model.MessageSource
import com.mine.mio.core.model.ProjectSkillStatus
import com.mine.mio.core.model.ThemeSettings
import com.mine.mio.core.model.WorkspaceHookRule
import com.mine.mio.core.model.WorkspaceHooksStatus
import com.mine.mio.feature.chat.component.ChatScaffoldContent
import com.mine.mio.feature.chat.component.WorkspaceHooksBannerBar
import com.mine.mio.feature.chat.component.WorkspaceProjectSkillsBannerBar
import com.mine.mio.feature.chat.composer.ComposerBindings
import com.mine.mio.feature.chat.message.MessageDisplayConfig
import com.mine.mio.feature.chat.message.parts.A2uiCard
import com.mine.mio.feature.chat.message.parts.A2uiCardHost
import com.mine.mio.feature.chat.message.parts.AssistantProcessTimeline
import com.mine.mio.feature.chat.message.parts.McpAppFullscreenDialog
import com.mine.mio.feature.chat.message.parts.ProcessExecutionSheetContent
import com.mine.mio.feature.chat.message.parts.ProcessTimelineEntry
import com.mine.mio.feature.chat.message.parts.SegmentActivity
import com.mine.mio.feature.chat.message.parts.sanitizeA2uiSliderRange
import com.mine.mio.feature.chat.message.parts.turnProcessPillTag
import com.mine.mio.feature.chat.pipeline.PreparedChatContent
import com.mine.mio.feature.chat.pipeline.PreparedMessage
import java.util.concurrent.atomic.AtomicInteger
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.floor
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.flowOf
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * T14 / T15 调用方 / T18 真宿主端到端试金石测试（位于 `src/testDebug/` 严守 S7b 调试包隔离）。
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], qualifiers = "w393dp-h840dp-xhdpi")
class ChatStageTouchstoneEndToEndTest {

    @get:Rule
    val compose = createComposeRule()

    @Before
    fun setUp() {
        DebugStylePackController.setEnabled(true)
        ChatStageTestHarness.start()
    }

    @After
    fun tearDown() {
        ChatStageTestHarness.stop()
        DebugStylePackController.setEnabled(false)
    }

    @Test
    fun t14_a2uiMioCatalogRoutesAllControlsThroughStyleKitAndHotSwitchesWithoutRebuildingHost() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val host = A2uiCardHost(context, A2uiActionBus())
        val spyControls = SpyControlRenderer(DevBrutalistPack.controlRenderer)
        val brutalistSurfaces = mutableListOf<Pair<SurfaceSlot, Shape>>()
        val brutalistDialogFills = mutableListOf<SurfaceFill>()
        val spyBrutalist = wrapPackWithSurfaceSpy(DevBrutalistPack.copy(controlRenderer = spyControls)) { slot, shape ->
            brutalistSurfaces += slot to shape
            if (slot == SurfaceSlot.DialogSurface) {
                brutalistDialogFills += LocalSurfaceEngine.current.surface(slot, null).fill
            }
        }
        val einkDialogFills = mutableListOf<SurfaceFill>()
        val spyEink = wrapPackWithSurfaceSpy(DevEinkPack) { slot, _ ->
            if (slot == SurfaceSlot.DialogSurface) {
                einkDialogFills += LocalSurfaceEngine.current.surface(slot, null).fill
            }
        }
        val distinctContainer = CutCornerShape(6.dp)
        val probeSurfaces = mutableListOf<Pair<SurfaceSlot, Shape>>()
        val probeControls = SpyControlRenderer(MioOriginalPack.controlRenderer)
        val probePack = wrapPackWithSurfaceSpy(
            MioOriginalPack.copy(
                id = "test_a2ui_container_probe",
                controlRenderer = probeControls,
                tokens = MioOriginalPack.tokens.copy(
                    shapes = MioOriginalPack.tokens.shapes.copy(container = distinctContainer),
                ),
            ),
        ) { slot, shape -> probeSurfaces += slot to shape }

        var activePack by mutableStateOf<StylePack>(probePack)
        var navForeground by mutableStateOf(true)
        val a2uiPart = ChatMessagePart.A2ui(raw = fullCatalogA2uiPayload())

        try {
            compose.setContent {
                CompositionLocalProvider(LocalNavForeground provides navForeground) {
                    MioTheme(styleKit = activePack, darkTheme = false) {
                        Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState())) {
                            A2uiCard(part = a2uiPart, partIndex = 0, ordinal = 0, host = host, hazeState = null)
                        }
                    }
                }
            }
            compose.waitUntil(10_000) {
                compose.onAllNodesWithText("主操作按钮", useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty()
            }
            compose.waitForIdle()

            assertTrue(
                "A2uiCard shell (CodeBlock) must consume mioShapes.container, got $probeSurfaces",
                probeSurfaces.any { it.first == SurfaceSlot.CodeBlock && it.second == distinctContainer },
            )
            assertTrue(
                "Top-level MioA2uiCard (depth=0) must NOT double-box with SurfaceSlot.Card, got $probeSurfaces",
                probeSurfaces.none { it.first == SurfaceSlot.Card },
            )
            assertTrue(
                "Nested MioA2uiCard (depth>0) must consume DialogInset + mioShapes.container, got $probeSurfaces",
                probeSurfaces.any { it.first == SurfaceSlot.DialogInset && it.second == distinctContainer },
            )
            compose.onNodeWithText("嵌套子卡内容", useUnmergedTree = true).assertExists()
            assertEquals(
                "A2uiShell must NOT poison colorScheme.surface to transparent inside A2uiCard",
                1f,
                requireNotNull(probeControls.lastSurfaceColor).alpha,
                0.001f,
            )
            assertTrue(
                "A2uiShell must NOT poison colorScheme.outline to transparent inside A2uiCard",
                requireNotNull(probeControls.lastOutlineColor).alpha > 0f,
            )

            // 热切风格包至 DevBrutalistPack（不重建 A2uiCardHost）
            spyControls.reset()
            brutalistSurfaces.clear()
            brutalistDialogFills.clear()
            compose.runOnIdle { activePack = spyBrutalist }
            compose.waitForIdle()

            assertEquals(1f, requireNotNull(spyControls.lastSurfaceColor).alpha, 0.001f)
            assertTrue(requireNotNull(spyControls.lastOutlineColor).alpha > 0f)
            assertTrue("MioA2uiButton(Primary) -> controlRenderer.Button", spyControls.buttonCalls > 0)
            assertTrue(
                "MioA2uiButton(Secondary) -> controlRenderer.OutlinedButton/TonalButton",
                spyControls.outlinedButtonCalls > 0 || spyControls.tonalButtonCalls > 0,
            )
            assertTrue("MioA2uiButton(Borderless) -> controlRenderer.TextButton", spyControls.textButtonCalls > 0)
            assertTrue("MioA2uiCheckBox -> controlRenderer.Checkbox", spyControls.checkboxCalls > 0)
            assertTrue("MioA2uiSlider -> controlRenderer.Slider", spyControls.sliderCalls > 0)
            assertTrue(
                "MioA2uiDivider + MioScrollableTabRow(MioDivider) >= 2 Divider calls, got ${spyControls.dividerCalls}",
                spyControls.dividerCalls >= 2,
            )
            assertTrue("MioA2uiChoicePicker(Chips) -> controlRenderer.Chip", spyControls.chipCalls > 0)
            assertTrue("MioA2uiChoicePicker(MutuallyExclusive) -> controlRenderer.RadioButton", spyControls.radioButtonCalls > 0)
            assertTrue("MioA2uiTextField -> EditorTextField -> controlRenderer.TextFieldFrame", spyControls.textFieldFrameCalls > 0)
            compose.onNodeWithContentDescription("备注输入框. 填写附加说明", useUnmergedTree = true).assertExists()
            assertTrue(
                "All A2UI surfaces under DevBrutalistPack must be 0dp sharp, got $brutalistSurfaces",
                brutalistSurfaces.isNotEmpty() && brutalistSurfaces.all { (_, s) -> isSharpZeroCornerOutline(s) },
            )

            // MioA2uiModal 走 MioSurfaceDialog（SurfaceSlot.DialogSurface）不透明底色，且服从 LocalNavForeground
            compose.onNodeWithText("打开弹窗", useUnmergedTree = true).performScrollTo().performClick()
            compose.waitForIdle()
            compose.onNodeWithText("弹窗正文内容", useUnmergedTree = true).assertIsDisplayed()
            assertTrue("MioA2uiModal must paint DialogSurface", brutalistSurfaces.any { it.first == SurfaceSlot.DialogSurface })
            val brutalistModalSolid = requireNotNull(brutalistDialogFills.lastOrNull() as? SurfaceFill.Solid) {
                "DevBrutalist MioA2uiModal DialogSurface must resolve to SurfaceFill.Solid, got $brutalistDialogFills"
            }
            assertEquals("DevBrutalist MioA2uiModal DialogSurface must be opaque (alpha=1f)", 1f, brutalistModalSolid.color.alpha, 0.001f)

            // 热切至 DevEinkPack 后弹窗表面同样必须不透明（杜绝 colorScheme.surface 透明穿底）
            einkDialogFills.clear()
            compose.runOnIdle { activePack = spyEink }
            compose.waitForIdle()
            compose.onNodeWithText("弹窗正文内容", useUnmergedTree = true).assertIsDisplayed()
            val einkModalSolid = requireNotNull(einkDialogFills.lastOrNull() as? SurfaceFill.Solid) {
                "DevEink MioA2uiModal DialogSurface must resolve to SurfaceFill.Solid, got $einkDialogFills"
            }
            assertEquals("DevEink MioA2uiModal DialogSurface must be opaque (alpha=1f)", 1f, einkModalSolid.color.alpha, 0.001f)

            compose.runOnIdle { navForeground = false }
            compose.waitForIdle()
            assertTrue(
                "MioA2uiModal must unmount when LocalNavForeground=false",
                compose.onAllNodesWithText("弹窗正文内容", useUnmergedTree = true).fetchSemanticsNodes().isEmpty(),
            )
        } finally {
            host.dispose()
        }
    }

    @Test
    fun t14_a2uiSliderGuardsNonFiniteValues() {
        val (nanMin, nanMax, nanVal) = sanitizeA2uiSliderRange(Float.NaN, Float.NaN, Float.NaN)
        assertTrue(nanMin.isFinite() && nanMax.isFinite() && nanMax > nanMin && nanVal in nanMin..nanMax)
        val (infMin, infMax, infVal) = sanitizeA2uiSliderRange(Float.NEGATIVE_INFINITY, Float.POSITIVE_INFINITY, Float.POSITIVE_INFINITY)
        assertTrue(infMin.isFinite() && infMax.isFinite() && infMax > infMin && infVal in infMin..infMax)
        val (invMin, invMax, invVal) = sanitizeA2uiSliderRange(10f, 5f, 99f)
        assertEquals(10f, invMin, 0.001f)
        assertEquals(11f, invMax, 0.001f)
        assertEquals(11f, invVal, 0.001f)

        val context = ApplicationProvider.getApplicationContext<Context>()
        val host = A2uiCardHost(context, A2uiActionBus())
        val nonFiniteSliderPayload = ChatMessagePart.A2ui(
            raw = """
                <a2ui-json>
                [
                  {"version":"v0.9","createSurface":{"surfaceId":"s-inf","catalogId":"https://a2ui.org/specification/v0_9/catalogs/basic/catalog.json"}},
                  {"version":"v0.9","updateComponents":{"surfaceId":"s-inf","components":[
                    {"id":"root","component":"Card","child":"sl_inf"},
                    {"id":"sl_inf","component":"Slider","label":"极值滑块","min":-1e39,"max":1e39,"value":1e39}
                  ]}}
                ]
                </a2ui-json>
            """.trimIndent(),
        )
        try {
            compose.setContent {
                Column(Modifier.fillMaxSize()) {
                    MioTheme(styleKit = DevBrutalistPack, darkTheme = false) {
                        A2uiCard(part = nonFiniteSliderPayload, partIndex = 0, ordinal = 0, host = host, hazeState = null)
                    }
                }
            }
            compose.waitUntil(10_000) {
                compose.onAllNodesWithText("极值滑块", useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty()
            }
            compose.onNodeWithText("极值滑块", useUnmergedTree = true).assertIsDisplayed()
        } finally {
            host.dispose()
        }
    }

    @Test
    fun t15_mcpAppDialogHonorsLocalNavForegroundAndMountsMioWebHostScaffold() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val getByIdCount = AtomicInteger(0)
        val fakeRepo = object : McpServerRepository {
            override val servers: Flow<List<McpServer>> = flowOf(emptyList())
            override suspend fun getById(id: String): McpServer? { getByIdCount.incrementAndGet(); return null }
            override suspend fun upsert(server: McpServer) = Unit
            override suspend fun delete(id: String) = Unit
        }
        val fakeRegistry = object : McpToolRegistry {
            override val connectionStates: StateFlow<Map<String, McpConnectionState>> = MutableStateFlow(emptyMap())
            override suspend fun listTools(server: McpServer): List<Tool> = emptyList()
            override fun cachedTools(): List<Tool> = emptyList()
            override fun cachedToolCounts(): Map<String, Int> = emptyMap()
            override suspend fun check(server: McpServer) = Unit
            override fun invalidate(serverId: String) = Unit
        }
        val spyControls = SpyControlRenderer(DevBrutalistPack.controlRenderer)
        val part = ChatMessagePart.McpApp("mcp-s1", "chart_tool", "ui://chart/demo", "MCP 图表工作台")
        var navForeground by mutableStateOf(false)

        compose.setContent {
            CompositionLocalProvider(LocalNavForeground provides navForeground) {
                MioTheme(styleKit = DevBrutalistPack.copy(controlRenderer = spyControls), darkTheme = false) {
                    McpAppFullscreenDialog(part = part, onDismiss = {}, serverRepo = fakeRepo, registry = fakeRegistry)
                }
            }
        }
        compose.waitForIdle()
        assertTrue(compose.onAllNodesWithText("MCP 图表工作台", useUnmergedTree = true).fetchSemanticsNodes().isEmpty())
        assertEquals("Must not load MCP server while backgrounded", 0, getByIdCount.get())

        compose.runOnIdle { navForeground = true }
        compose.waitUntil(5_000) {
            compose.onAllNodesWithText("MCP 图表工作台", useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty()
        }
        compose.waitForIdle()
        compose.onNodeWithText("MCP 图表工作台").assertIsDisplayed()
        compose.onNodeWithContentDescription(context.getString(R.string.chat_mcp_app_close)).assertIsDisplayed()
        compose.onNodeWithContentDescription(context.getString(R.string.chat_mcp_app_reload)).assertIsDisplayed()
        assertTrue("MioWebHostScaffold must render MioDivider via controlRenderer.Divider", spyControls.dividerCalls > 0)

        compose.runOnIdle { navForeground = false }
        compose.waitForIdle()
        assertTrue(compose.onAllNodesWithText("MCP 图表工作台", useUnmergedTree = true).fetchSemanticsNodes().isEmpty())
    }

    @Test
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    fun t15_bannersAndProcessEventMarkerUseSurfaceSlotsWithZeroShadowUnderDevEink() {
        val observed = mutableListOf<Pair<SurfaceSlot, Shape>>()
        val spiedEink = wrapPackWithSurfaceSpy(DevEinkPack) { slot, shape -> observed += slot to shape }
        val tamperedHooks = WorkspaceHooksStatus(
            workspaceId = "ws-1", exists = true, trusted = false, sha256 = "sha-new", trustedSha256 = "sha-old",
            hooks = listOf(WorkspaceHookRule(event = "PreToolUse", command = "echo check")),
        )
        val normalHooks = WorkspaceHooksStatus(
            workspaceId = "ws-2", exists = true, trusted = false, sha256 = "sha-1", trustedSha256 = null,
            hooks = listOf(WorkspaceHookRule(event = "PostToolUse", command = "echo ok")),
        )
        val tamperedSkills = listOf(
            ProjectSkillStatus(name = "deploy", relPath = ".agents/skills/deploy/SKILL.md", dirRelPath = ".agents/skills/deploy", sha256 = "s-new", trustedSha256 = "s-old", trusted = false),
        )
        val normalSkills = listOf(
            ProjectSkillStatus(name = "lint", relPath = ".agents/skills/lint/SKILL.md", dirRelPath = ".agents/skills/lint", sha256 = "s-1", trustedSha256 = null, trusted = false),
        )
        val eventTimeline = AssistantProcessTimeline(
            entries = listOf(ProcessTimelineEntry.EventMarker(MessageSource.GOAL, null, "目标续跑回执", "完整回执正文", "ev-1")),
            activity = SegmentActivity.Done(0f, tools = 0, hooks = 0),
            thinkingSeconds = 0f, thinkingRunning = false, thinkingCount = 0, toolCount = 0, hookCount = 0, eventCount = 1,
            runningToolName = null, runningHookTitle = null, hasRunningStep = false, hasFailedStep = false, hasProcess = true,
        )

        compose.setContent {
            CompositionLocalProvider(LocalDensity provides Density(1f)) {
                MioTheme(styleKit = spiedEink, darkTheme = false) {
                    Column(
                        modifier = Modifier.fillMaxSize().background(Color.White).padding(vertical = 12.dp).testTag("eink_t15_stage"),
                        verticalArrangement = Arrangement.spacedBy(16.dp),
                    ) {
                        WorkspaceHooksBannerBar(tamperedHooks, {}, {}, Modifier.testTag("eink_hooks_tampered"))
                        WorkspaceHooksBannerBar(normalHooks, {}, {}, Modifier.testTag("eink_hooks_normal"))
                        WorkspaceProjectSkillsBannerBar(tamperedSkills, {}, {}, Modifier.testTag("eink_skills_tampered"))
                        WorkspaceProjectSkillsBannerBar(normalSkills, {}, {}, Modifier.testTag("eink_skills_normal"))
                        Box(Modifier.fillMaxWidth().height(180.dp)) {
                            ProcessExecutionSheetContent("m-eink-ev", eventTimeline, isLiveStreaming = false)
                        }
                    }
                }
            }
        }
        compose.waitForIdle()

        val slots = observed.map { it.first }.toSet()
        assertTrue("Tampered banners must use SurfaceSlot.SnackbarError, got $slots", SurfaceSlot.SnackbarError in slots)
        assertTrue("Untrusted banners must use SurfaceSlot.Card, got $slots", SurfaceSlot.Card in slots)
        assertTrue("ProcessEventMarkerRow must use SurfaceSlot.DialogInset, got $slots", SurfaceSlot.DialogInset in slots)
        assertTrue("All DevEink shapes must be 0dp sharp, got $observed", observed.all { (_, s) -> isSharpZeroCornerOutline(s) })

        for (tag in listOf("eink_hooks_tampered", "eink_hooks_normal", "eink_skills_tampered", "eink_skills_normal")) {
            val mods = compose.onNodeWithTag(tag, useUnmergedTree = true).fetchSemanticsNode().layoutInfo.getModifierInfo().map { it.modifier.toString() }
            assertTrue("$tag must NOT attach any Shadow modifier under DevEinkPack, got $mods", mods.none { it.contains("Shadow", ignoreCase = true) })
        }

        val stageBounds = compose.onNodeWithTag("eink_t15_stage").fetchSemanticsNode().boundsInRoot
        val pixels = compose.onNodeWithTag("eink_t15_stage").captureToImage().toPixelMap()
        for (tag in listOf("eink_hooks_tampered", "eink_skills_tampered")) {
            val b = compose.onNodeWithTag(tag).fetchSemanticsNode().boundsInRoot
            val left = ceil(b.left - stageBounds.left).toInt() + 16
            val right = floor(b.right - stageBounds.left).toInt() - 16
            val bottom = floor(b.bottom - stageBounds.top).toInt()
            var nonWhite = 0
            for (y in (bottom + 2)..minOf(bottom + 10, pixels.height - 1)) {
                for (x in left..right) {
                    val c = pixels[x, y]
                    if (c.red < 0.99f || c.green < 0.99f || c.blue < 0.99f) nonWhite += 1
                }
            }
            assertEquals("DevEinkPack $tag must render ZERO shadow pixels below banner", 0, nonWhite)
        }
    }

    @Test
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    fun t18_chatStageEndToEndTouchstoneUnderDevBrutalistAndDevEink() {
        DebugStylePackController.setEnabled(true)
        val codeSnippet = "fun greet(name: String): String = \"Hello \$name\""
        val userMsg = ChatMessage("u-t18", ChatRole.User, listOf(ChatMessagePart.Text("请展示函数与工具条")))
        val assistantMsg = ChatMessage(
            id = "a-t18",
            role = ChatRole.Assistant,
            parts = listOf(
                ChatMessagePart.Tool("read_file", "{\"ok\":true}", arguments = "{\"path\":\"Main.kt\"}", toolCallId = "tool-t18-1"),
                ChatMessagePart.Text("实现示例：\n```kotlin\n$codeSnippet\n```"),
            ),
        )
        val preparedPages = MutableStateFlow(
            mapOf(
                "s-t18" to PreparedChatContent(
                    messages = listOf(userMsg, assistantMsg),
                    versions = mapOf("u-t18" to listOf("u-t18"), "a-t18" to listOf("a-t18")),
                    bodies = mapOf(
                        "u-t18" to PreparedMessage.plain(userMsg, markdownEnabled = true, latexEnabled = false),
                        "a-t18" to PreparedMessage.plain(assistantMsg, markdownEnabled = true, latexEnabled = false),
                    ),
                    hasOlder = false,
                    newerCount = 0,
                ),
            ),
        )

        var activePackId by mutableStateOf(DevBrutalistPack.id)
        var capturedPackId: String? = null
        var capturedCodeColors: CodeHighlightColors? = null
        var capturedBodyFont: FontFamily? = null
        var capturedLocalBodyFont: FontFamily? = null
        var capturedCodeFont: FontFamily? = null
        var capturedShapes: StyleShapeTokens? = null
        var capturedSlotStyles: Map<SurfaceSlot, SurfaceStyle> = emptyMap()

        compose.setContent {
            ProvideMioStyleHost(
                themeSettings = ThemeSettings(colorMode = ColorMode.Light),
                effectSettings = EffectSettings(styleKitId = activePackId),
                isDark = false,
            ) {
                val activeKit = LocalMioStyleKit.current
                assertEquals(activePackId, activeKit.id)
                capturedPackId = activeKit.id
                capturedCodeColors = MaterialTheme.codeHighlightColors
                capturedBodyFont = MaterialTheme.typography.bodyLarge.fontFamily
                capturedLocalBodyFont = LocalBodyFonts.current.fontFamily
                capturedCodeFont = MaterialTheme.mioCodeFontFamily
                capturedShapes = activeKit.tokens.shapes
                val engine = LocalSurfaceEngine.current
                capturedSlotStyles = SurfaceSlot.entries.associateWith { slot -> engine.surface(slot, null) }
                Box(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background).testTag("t18_stage")) {
                    ChatScaffoldContent(
                        chrome = ChatChromeState(sessionId = "s-t18", hasMessages = true),
                        composer = ComposerBindings(modelName = "Mio-Touchstone"),
                        displayConfig = MessageDisplayConfig(
                            assistantName = "Mio", markdownEnabled = true, latexEnabled = false,
                            avatarSurge = false, messageBubble = true,
                        ),
                        preparedPagesFlow = preparedPages,
                        onMenuClick = {}, onNewChatClick = {}, onRegenerate = {},
                        onSwipeVersion = { _, _ -> }, onDeleteMessage = {}, onEditMessage = { _, _ -> }, onLoadPage = {},
                    )
                }
            }
        }
        val toolPillTag = turnProcessPillTag("a-t18")
        compose.waitUntil(10_000) {
            compose.onAllNodesWithText(codeSnippet, substring = true, useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty()
        }
        compose.waitForIdle()

        // 1. DevBrutalistPack 断言：真 ProvideMioStyleHost 解析无回退、主舞台/代码块/工具胶囊在场、LocalBodyFonts 同源等宽、全槽 0 软阴影、全直角
        assertEquals(DevBrutalistPack.id, capturedPackId)
        compose.onNodeWithTag("mio_chat_menu").assertIsDisplayed()
        compose.onNodeWithTag("mio_chat_new").assertIsDisplayed()
        compose.onNodeWithTag("mio_chat_input").assertIsDisplayed()
        compose.onNodeWithTag("mio_chat_send_stop").assertIsDisplayed()
        compose.onNodeWithTag(toolPillTag, useUnmergedTree = true).assertIsDisplayed()
        compose.onNodeWithText("1 个工具", useUnmergedTree = true).assertIsDisplayed()
        compose.onNodeWithText(codeSnippet, substring = true, useUnmergedTree = true).assertIsDisplayed()
        assertEquals(JetBrainsMono, capturedBodyFont)
        assertEquals(JetBrainsMono, capturedLocalBodyFont)
        assertEquals(JetBrainsMono, capturedCodeFont)
        assertEquals(SurfaceSlot.entries.size, capturedSlotStyles.size)
        assertTrue(
            "DevBrutalistPack stage must have 0 soft shadows across all SurfaceSlots",
            capturedSlotStyles.values.all { st -> st.elevation == 0.dp && st.outerShadows.all { it.radius == 0.dp } },
        )
        val brutalistShapes = requireNotNull(capturedShapes)
        assertTrue(
            "DevBrutalistPack stage must keep 0dp sharp corners across all semantic shapes",
            listOf(
                brutalistShapes.container, brutalistShapes.control, brutalistShapes.pill,
                brutalistShapes.avatar, brutalistShapes.bubble, brutalistShapes.overlay, brutalistShapes.shapeFor(22.dp),
            ).all(::isSharpZeroCornerOutline),
        )

        // 2. 热切 DevEinkPack 断言：真 ProvideMioStyleHost 解析无回退、工具胶囊在场、0 阴影/高程、全直角、代码块与工具胶囊纯灰阶且零软阴影边缘
        compose.runOnIdle { activePackId = DevEinkPack.id }
        compose.waitForIdle()
        assertEquals("Hot-switch to DevEinkPack must update LocalMioStyleKit via ProvideMioStyleHost", DevEinkPack.id, capturedPackId)
        compose.waitUntil(10_000) {
            compose.onAllNodesWithText(codeSnippet, substring = true, useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty()
        }
        compose.waitForIdle()

        assertEquals(DevEinkPack.id, capturedPackId)
        compose.onNodeWithTag("mio_chat_menu").assertIsDisplayed()
        compose.onNodeWithTag("mio_chat_new").assertIsDisplayed()
        compose.onNodeWithTag("mio_chat_input").assertIsDisplayed()
        compose.onNodeWithTag("mio_chat_send_stop").assertIsDisplayed()
        compose.onNodeWithTag(toolPillTag, useUnmergedTree = true).assertIsDisplayed()
        compose.onNodeWithText("1 个工具", useUnmergedTree = true).assertIsDisplayed()
        assertTrue(
            "DevEinkPack stage must have strictly zero elevation & shadows across all SurfaceSlots",
            capturedSlotStyles.values.all { st -> st.elevation == 0.dp && st.outerShadows.isEmpty() && st.innerShadows.isEmpty() },
        )
        val einkShapes = requireNotNull(capturedShapes)
        assertTrue(
            "DevEinkPack stage must keep 0dp sharp corners across all semantic shapes",
            listOf(
                einkShapes.container, einkShapes.control, einkShapes.pill,
                einkShapes.avatar, einkShapes.bubble, einkShapes.overlay, einkShapes.shapeFor(22.dp),
            ).all(::isSharpZeroCornerOutline),
        )
        val pillMods = compose.onNodeWithTag(toolPillTag, useUnmergedTree = true)
            .fetchSemanticsNode().layoutInfo.getModifierInfo().map { it.modifier.toString() }
        assertTrue("DevEinkPack tool pill must NOT attach Shadow modifier, got $pillMods", pillMods.none { it.contains("Shadow", ignoreCase = true) })
        val einkColors = requireNotNull(capturedCodeColors)
        val tokens = listOf(
            einkColors.keyword, einkColors.string, einkColors.number, einkColors.comment, einkColors.function,
            einkColors.operator, einkColors.punctuation, einkColors.className, einkColors.property, einkColors.boolean,
            einkColors.variable, einkColors.tag, einkColors.attrName, einkColors.attrValue, einkColors.fallback,
        )
        assertTrue("DevEinkPack codeHighlightColors must be 100% grayscale", tokens.all { c -> c.red == c.green && c.green == c.blue })

        val codePixels = compose.onNodeWithText(codeSnippet, substring = true, useUnmergedTree = true).captureToImage().toPixelMap()
        assertTrue("Code block bitmap must be non-empty", codePixels.width > 0 && codePixels.height > 0)
        var inkPixels = 0
        for (y in 0 until codePixels.height) {
            for (x in 0 until codePixels.width) {
                val c = codePixels[x, y]
                assertTrue(
                    "DevEinkPack code block pixel ($x,$y) must be pure grayscale, got $c",
                    abs(c.red - c.green) <= 0.01f && abs(c.green - c.blue) <= 0.01f,
                )
                if (c.red < 0.5f) inkPixels += 1
            }
        }
        assertTrue("DevEinkPack code block must draw visible dark ink pixels, got $inkPixels", inkPixels > 20)

        val pillPixels = compose.onNodeWithTag(toolPillTag, useUnmergedTree = true).captureToImage().toPixelMap()
        assertTrue("Tool pill bitmap must be non-empty", pillPixels.width > 0 && pillPixels.height > 0)
        for (y in 0 until pillPixels.height) {
            for (x in 0 until pillPixels.width) {
                val c = pillPixels[x, y]
                assertTrue(
                    "DevEinkPack tool pill pixel ($x,$y) must be pure grayscale, got $c",
                    abs(c.red - c.green) <= 0.01f && abs(c.green - c.blue) <= 0.01f,
                )
            }
        }
        // Check pure white edge immediately below tool pill on stage bitmap (zero soft shadow bleed)
        val stageBounds = compose.onNodeWithTag("t18_stage").fetchSemanticsNode().boundsInRoot
        val pillBounds = compose.onNodeWithTag(toolPillTag, useUnmergedTree = true).fetchSemanticsNode().boundsInRoot
        val stagePixels = compose.onNodeWithTag("t18_stage").captureToImage().toPixelMap()
        val pLeft = ceil(pillBounds.left - stageBounds.left).toInt() + 4
        val pRight = floor(pillBounds.right - stageBounds.left).toInt() - 4
        val pBottom = floor(pillBounds.bottom - stageBounds.top).toInt()
        if (pRight > pLeft && pBottom + 4 < stagePixels.height) {
            var shadowBleed = 0
            for (y in (pBottom + 2)..(pBottom + 4)) {
                for (x in pLeft..pRight) {
                    val c = stagePixels[x, y]
                    if (c.red < 0.99f || c.green < 0.99f || c.blue < 0.99f) shadowBleed += 1
                }
            }
            assertEquals("DevEinkPack tool pill must render ZERO soft-shadow pixels below pill", 0, shadowBleed)
        }
    }

    private fun fullCatalogA2uiPayload(): String = """
        <a2ui-json>
        [
          {"version":"v0.9","createSurface":{"surfaceId":"s-full","catalogId":"https://a2ui.org/specification/v0_9/catalogs/basic/catalog.json"}},
          {"version":"v0.9","updateComponents":{"surfaceId":"s-full","components":[
            {"id":"root","component":"Card","child":"col"},
            {"id":"col","component":"Column","children":["nested_card","btn_p","btn_s","btn_b","cb_a","sl_t","div_h","pk_c","pk_r","tabs","tf_n","modal"]},
            {"id":"nested_card","component":"Card","child":"nested_card_lbl"},
            {"id":"nested_card_lbl","component":"Text","text":"嵌套子卡内容"},
            {"id":"btn_p","component":"Button","variant":"primary","child":"btn_p_l","action":{"event":{"name":"p"}}},
            {"id":"btn_p_l","component":"Text","text":"主操作按钮"},
            {"id":"btn_s","component":"Button","variant":"default","child":"btn_s_l","action":{"event":{"name":"s"}}},
            {"id":"btn_s_l","component":"Text","text":"次操作按钮"},
            {"id":"btn_b","component":"Button","variant":"borderless","child":"btn_b_l","action":{"event":{"name":"b"}}},
            {"id":"btn_b_l","component":"Text","text":"无边框按钮"},
            {"id":"cb_a","component":"CheckBox","label":"同意协议","value":false},
            {"id":"sl_t","component":"Slider","label":"温度","min":0,"max":100,"value":50},
            {"id":"div_h","component":"Divider","axis":"horizontal"},
            {"id":"pk_c","component":"ChoicePicker","label":"标签多选","variant":"multipleSelection","displayStyle":"chips","options":[{"label":"选项A","value":"a"},{"label":"选项B","value":"b"}],"value":["a"]},
            {"id":"pk_r","component":"ChoicePicker","label":"单选模式","variant":"mutuallyExclusive","displayStyle":"checkbox","options":[{"label":"模式X","value":"x"},{"label":"模式Y","value":"y"}],"value":["x"]},
            {"id":"tabs","component":"Tabs","tabs":[{"title":"页签一","child":"t1"},{"title":"页签二","child":"t2"}]},
            {"id":"t1","component":"Text","text":"页签一内容"},
            {"id":"t2","component":"Text","text":"页签二内容"},
            {"id":"tf_n","component":"TextField","label":"备注","value":"默认内容","accessibility":{"label":"备注输入框","description":"填写附加说明"}},
            {"id":"modal","component":"Modal","trigger":"m_btn","content":"m_body"},
            {"id":"m_btn","component":"Button","variant":"primary","child":"m_lbl","action":{"event":{"name":"open"}}},
            {"id":"m_lbl","component":"Text","text":"打开弹窗"},
            {"id":"m_body","component":"Text","text":"弹窗正文内容"}
          ]}}
        ]
        </a2ui-json>
    """.trimIndent()

    private fun wrapPackWithSurfaceSpy(pack: StylePack, onSurface: @Composable (SurfaceSlot, Shape) -> Unit): StylePack =
        pack.copy(
            surfaceCompiler = { palette, isDark, tuning, allowGlass ->
                val compiled = pack.surfaceCompiler(palette, isDark, tuning, allowGlass)
                fun SurfaceSpecPack.attachSpy(): SurfaceSpecPack = SurfaceSpecPack(
                    SurfaceSlot.entries.associateWith { slot ->
                        val orig = this[slot]
                        val prevMod = orig.customModifier
                        orig.copy(customModifier = { shape -> onSurface(slot, shape); if (prevMod != null) prevMod(shape) else this })
                    },
                )
                CompiledSurfacePack(compiled.glassAllowedSlots.attachSpy(), compiled.opaqueFallbackSlots.attachSpy(), compiled.semantics)
            },
        )

    private fun isSharpZeroCornerOutline(shape: Shape): Boolean =
        when (val o = shape.createOutline(Size(120f, 60f), LayoutDirection.Ltr, Density(1f))) {
            is Outline.Rectangle -> true
            is Outline.Rounded -> with(o.roundRect) {
                topLeftCornerRadius.x == 0f && topLeftCornerRadius.y == 0f &&
                    topRightCornerRadius.x == 0f && topRightCornerRadius.y == 0f &&
                    bottomRightCornerRadius.x == 0f && bottomRightCornerRadius.y == 0f &&
                    bottomLeftCornerRadius.x == 0f && bottomLeftCornerRadius.y == 0f
            }
            is Outline.Generic -> false
        }

    private class SpyControlRenderer(private val delegate: MioControlRenderer) : DefaultControlRenderer() {
        var buttonCalls = 0
        var tonalButtonCalls = 0
        var outlinedButtonCalls = 0
        var textButtonCalls = 0
        var checkboxCalls = 0
        var radioButtonCalls = 0
        var sliderCalls = 0
        var dividerCalls = 0
        var chipCalls = 0
        var textFieldFrameCalls = 0
        var lastSurfaceColor: Color? = null
        var lastOutlineColor: Color? = null

        fun reset() {
            buttonCalls = 0; tonalButtonCalls = 0; outlinedButtonCalls = 0; textButtonCalls = 0
            checkboxCalls = 0; radioButtonCalls = 0; sliderCalls = 0; dividerCalls = 0; chipCalls = 0; textFieldFrameCalls = 0
            lastSurfaceColor = null; lastOutlineColor = null
        }

        @Composable
        override fun Button(onClick: () -> Unit, modifier: Modifier, enabled: Boolean, shape: Shape?, colors: ButtonColors?, contentPadding: PaddingValues, content: @Composable RowScope.() -> Unit) {
            lastSurfaceColor = MaterialTheme.colorScheme.surface
            lastOutlineColor = MaterialTheme.colorScheme.outline
            buttonCalls += 1; delegate.Button(onClick, modifier, enabled, shape, colors, contentPadding, content)
        }

        @Composable
        override fun TonalButton(onClick: () -> Unit, modifier: Modifier, enabled: Boolean, shape: Shape?, colors: ButtonColors?, contentPadding: PaddingValues, content: @Composable RowScope.() -> Unit) {
            tonalButtonCalls += 1; delegate.TonalButton(onClick, modifier, enabled, shape, colors, contentPadding, content)
        }

        @Composable
        override fun OutlinedButton(onClick: () -> Unit, modifier: Modifier, enabled: Boolean, shape: Shape?, colors: ButtonColors?, border: BorderStroke?, contentPadding: PaddingValues, content: @Composable RowScope.() -> Unit) {
            outlinedButtonCalls += 1; delegate.OutlinedButton(onClick, modifier, enabled, shape, colors, border, contentPadding, content)
        }

        @Composable
        override fun TextButton(onClick: () -> Unit, modifier: Modifier, enabled: Boolean, shape: Shape?, colors: ButtonColors?, contentPadding: PaddingValues, content: @Composable RowScope.() -> Unit) {
            textButtonCalls += 1; delegate.TextButton(onClick, modifier, enabled, shape, colors, contentPadding, content)
        }

        @Composable
        override fun Checkbox(checked: Boolean, onCheckedChange: ((Boolean) -> Unit)?, modifier: Modifier, enabled: Boolean, colors: CheckboxColors?) {
            checkboxCalls += 1; delegate.Checkbox(checked, onCheckedChange, modifier, enabled, colors)
        }

        @Composable
        override fun RadioButton(selected: Boolean, onClick: (() -> Unit)?, modifier: Modifier, enabled: Boolean, colors: RadioButtonColors?) {
            radioButtonCalls += 1; delegate.RadioButton(selected, onClick, modifier, enabled, colors)
        }

        @Composable
        override fun Slider(value: Float, onValueChange: (Float) -> Unit, modifier: Modifier, enabled: Boolean, valueRange: ClosedFloatingPointRange<Float>, steps: Int, onValueChangeFinished: (() -> Unit)?) {
            sliderCalls += 1; delegate.Slider(value, onValueChange, modifier, enabled, valueRange, steps, onValueChangeFinished)
        }

        @Composable
        override fun Divider(modifier: Modifier, thickness: Dp, color: Color) {
            dividerCalls += 1; delegate.Divider(modifier, thickness, color)
        }

        @Composable
        override fun Chip(selected: Boolean, onClick: () -> Unit, label: @Composable () -> Unit, modifier: Modifier, enabled: Boolean, leadingIcon: (@Composable () -> Unit)?) {
            chipCalls += 1; delegate.Chip(selected, onClick, label, modifier, enabled, leadingIcon)
        }

        @Composable
        override fun TextFieldFrame(modifier: Modifier, label: String?, labelStyle: TextStyle?, supportingText: String?, isError: Boolean, shape: Shape?, content: @Composable (Modifier, (@Composable () -> Unit)?, (@Composable () -> Unit)?) -> Unit) {
            textFieldFrameCalls += 1; delegate.TextFieldFrame(modifier, label, labelStyle, supportingText, isError, shape, content)
        }
    }
}

package com.mine.mio.feature.chat.component

import androidx.compose.runtime.collectAsState

import android.content.Context
import android.graphics.Bitmap
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.layout.LookaheadScope
import androidx.compose.ui.node.RootForTest
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ApplicationProvider
import com.mine.mio.core.contentui.cache.FinalMarkdownDiskStore
import com.mine.mio.core.contentui.render.MarkdownParseCache
import com.mine.mio.core.designsystem.theme.MioTheme
import com.mine.mio.core.domain.repository.SettingsRepository
import com.mine.mio.core.model.ChatMessage
import com.mine.mio.core.model.ChatMessagePart
import com.mine.mio.core.model.ChatRole
import com.mine.mio.core.model.GenerationStats
import com.mine.mio.core.model.TokenUsage
import com.mine.mio.feature.chat.ChatTimelineStore
import com.mine.mio.feature.chat.ChatUiState
import com.mine.mio.feature.chat.pipeline.DisplayRegexPartCache
import com.mine.mio.feature.chat.message.MessageDisplayConfig
import com.mine.mio.feature.chat.viewstate.SavedScroll
import com.mine.mio.feature.chat.viewstate.SavedScrollStore
import com.mine.mio.feature.chat.pipeline.FinalMarkdownCache
import com.mine.mio.feature.chat.message.parts.richtext.richcontent.RichContentHost
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.koin.android.ext.koin.androidContext
import org.koin.core.context.startKoin
import org.koin.core.context.stopKoin
import org.koin.dsl.module
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

// 单轨原位完结 + Drain 排空 + 云端多工具多表格收尾零闪烁回归测试（含真实 LookaheadScope + Native 像素比对）。
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], qualifiers = "w393dp-h800dp-xhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class CloudCompletionTableFlickerReproTest {
    @get:Rule val compose = createComposeRule()
    @get:Rule val files = TemporaryFolder()

    private var state by mutableStateOf(ChatUiState())
    private val padding = PaddingValues(bottom = 80.dp)
    private lateinit var root: RootForTest

    @Before fun setup() {
        MarkdownParseCache.clearForTest()
        DisplayRegexPartCache.clearForTest()
        val context: Context = ApplicationProvider.getApplicationContext()
        val markdown = FinalMarkdownCache(FinalMarkdownDiskStore(files.newFolder()))
        startKoin {
            androidContext(context)
            modules(module {
                single { markdown }
            })
        }
        compose.mainClock.autoAdvance = false
    }

    @After fun teardown() {
        compose.mainClock.autoAdvance = true
        stopKoin()
        MarkdownParseCache.clearForTest()
        DisplayRegexPartCache.clearForTest()
    }

    private val finalReportMarkdown = """
实测完成，清理干净了喵。下面是评估报告 🐾

---

# 总体评级：**B+（工具设计思考很到位，但有一个「静默漏报」级别的硬伤）**

| 维度 | 评分 | 一句话 |
|---|---|---|
| 够用不够用 | ★★★★☆ | 日常（读改文件/跑命令/搜代码）100% 覆盖，没有缺口 |
| 方便不方便 | ★★★★★ | 参数语义、错误信息、路径容错都做得很好，几乎不用猜 |
| 高效不高效 | ★★★☆☆ | 小文件场景优秀，**大文件场景退化甚至失真** |
| 可信不可信 | ★★☆☆☆ | **grep 在 >512KB 文件上静默返回「没有匹配」，结果错误** |

---

## 一、硬伤（这个必须修）

### 🔴 P0：`workenv_grep` 在文件 > 512KB 时**静默跳过**，并报「没有匹配」

我做了完整的二分定位：

| 文件 | 大小 | 真实 `grep -c` | 工具返回 |
|---|---|---|---|
| `x_524288.txt` | 524,288 B | 19,654 | `250`（截断但方向对） |
| `x_524289.txt` | 524,289 B | 19,654 | **「没有匹配」** ❌ |
| `big.log` | 10.2 MB | 200,000 | **「没有匹配」** ❌ |
| `sz_1m~8m.txt` | 1–8 MB | 有匹配 | **「没有匹配」** ❌ |

---

## 二、效率实测

| 操作 | 工具 | 耗时 |
|---|---|---|
| 1000 文件 count 搜索 | `grep` | 一次性返回，快 |
| 200 文件 files_with_matches | `grep` | 快 |
| 200,000 行 grep（shell 基线） | `bash grep` | **7 ms** |
| 同上，走工具 | `grep` | **返回「没有匹配」** ❌ |
| 3MB 文件读取 | `read_file` | 落盘 + 截断，需二次回查 |
| 写 2MB 文本 | `write_file` | 上限 2MB，边界清晰 |
| 批量改 2 文件 | `apply_patch` | 原子，一次调用 ✔ |

**最后一句话总结喵：** 这套工具的「手感」是 A 级，但 `grep` 那个 512KB 静默跳过是信任级别的缺陷。（工作区恢复干净喵 🐾）
    """.trimIndent()

    private fun multiToolPrefixParts(includeBlankSeparators: Boolean): List<ChatMessagePart> = buildList {
        add(ChatMessagePart.Text("喵～这个我想认真答，所以先拿数据说话，做几组实测评估 🐾"))
        if (includeBlankSeparators) add(ChatMessagePart.Text("\n"))
        add(ChatMessagePart.Thinking("先建一批测试文件并测 grep", createdAt = 1L, finishedAt = 2L))
        add(ChatMessagePart.Tool("workenv_shell", "ok", arguments = """{"command":"mkdir bench"}""", running = false, toolCallId = "c1"))
        add(ChatMessagePart.Tool("workenv_grep", "0 matches", arguments = """{"pattern":"foo"}""", running = false, toolCallId = "c2"))
        add(ChatMessagePart.Text("这里疑点出现了喵——同一文件同一正则以两种方式运行，结果矛盾。先复现确认一下："))
        if (includeBlankSeparators) add(ChatMessagePart.Text("  \n"))
        add(ChatMessagePart.Tool("workenv_shell", "19654", arguments = """{"command":"grep -c foo big.log"}""", running = false, toolCallId = "c3"))
        add(ChatMessagePart.Tool("workenv_grep", "no match", arguments = """{"pattern":"foo","path":"bench"}""", running = false, toolCallId = "c4"))
        add(ChatMessagePart.Text("阈值确认：**大于 512KB 的文件会被整个跳过，却报「没有匹配」**。再测读取与写入边界："))
        if (includeBlankSeparators) add(ChatMessagePart.Text("\n"))
        add(ChatMessagePart.Tool("workenv_read_file", "524367 chars", arguments = """{"path":"bench/huge.txt"}""", running = false, toolCallId = "c5"))
        add(ChatMessagePart.Tool("workenv_apply_patch", "applied", arguments = """{"patch":"..."}""", running = false, toolCallId = "c6"))
    }

    private fun mountSwitcher(initialState: ChatUiState, topStagePin: Boolean = false) {
        val scroll = object : SavedScrollStore {
            override fun get(sessionId: String): SavedScroll? = null
            override fun set(sessionId: String, value: SavedScroll) = Unit
            override fun remove(sessionId: String) = Unit
        }
        state = initialState
        compose.setContent {
            val scope = androidx.compose.runtime.rememberCoroutineScope()
            val finalMarkdown = remember { org.koin.core.context.GlobalContext.get().get<FinalMarkdownCache>() }
            val pipeline = remember(scope, finalMarkdown) {
                com.mine.mio.feature.chat.pipeline.ChatPresentationPipeline(scope = scope, cache = finalMarkdown)
            }
            val pages by pipeline.pages.collectAsState()
            val config = remember(topStagePin) {
                MessageDisplayConfig(
                    markdownEnabled = true,
                    latexEnabled = true,
                    avatarSurge = false,
                    tokenStats = true,
                    pinUserMessage = topStagePin,
                )
            }
            val inputs = remember {
                com.mine.mio.feature.chat.pipeline.MarkdownDisplayInputs(
                    latex = true, skin = null, macro = null, markdown = true,
                )
            }
            androidx.compose.runtime.LaunchedEffect(state) {
                val sid = state.sessionId
                val cached = com.mine.mio.feature.chat.pipeline.CachedContent(state.messages, state.versions, state.liveReplyId)
                pipeline.submit(
                    com.mine.mio.feature.chat.pipeline.PresentationRequest(
                        sessionId = sid,
                        content = cached,
                        inputs = inputs,
                        saved = sid?.let(scroll::get),
                        generating = state.generating,
                        cold = state.coldSessionRestore,
                        loading = state.sessionLoading,
                        hasOlder = state.hasOlder,
                        newerCount = state.newerCount,
                    ),
                )
            }
            MioTheme {
                LookaheadScope {
                    val view = androidx.compose.ui.platform.LocalView.current as RootForTest
                    SideEffect { root = view }
                    Box(Modifier.fillMaxSize()) {
                        ChatSessionSwitcher(
                            uiState = state,
                            preparedPages = pages,
                            displayConfig = config,
                            savedScroll = scroll,
                            onRegenerate = {}, onSwipeVersion = { _, _ -> }, onDeleteMessage = {},
                            onEditMessage = { _, _ -> }, onLoadPage = {}, onWarmPages = {},
                            onJumpToLatest = {}, innerPadding = padding,
                        )
                    }
                }
            }
        }
    }

    // 回归 1：云端旧服务端兼容场景（DisplayEnded 先把 generating 翻成 false，liveReplyId 尚在等 HTTP reload），
    // 刷出的最后 3 行表格绝不能被冻结，必须立即顺滑逐行 Drain，且收尾帧零高度暴增、零表格重建、零强像素闪烁。
    @Test
    fun cloudDisplayEndedWithPendingReloadNeverFreezesOrSnapsFinalTable() {
        val userMsg = ChatMessage("u1", ChatRole.User, listOf(ChatMessagePart.Text("输出效率表格")), createdAt = 100L)
        val prefixLive = multiToolPrefixParts(true)
        val prefixPersisted = multiToolPrefixParts(false)
        val replyId = "reply-cloud-table-drain"
        val checkpointMsg = ChatMessage(replyId, ChatRole.Assistant, prefixPersisted, createdAt = 200L, modelId = "m1")

        val endOfTable3 = finalReportMarkdown.indexOf("**最后一句话总结喵：**").let { finalReportMarkdown.substring(0, it).trimEnd() }
        val midTable3 = endOfTable3.indexOf("| 3MB 文件读取 |")
        mountSwitcher(
            ChatUiState(
                messages = ChatTimelineStore.upsertMessage(
                    listOf(userMsg, checkpointMsg),
                    ChatMessage(replyId, ChatRole.Assistant, prefixLive + ChatMessagePart.Text(endOfTable3.take(80)), createdAt = 200L, modelId = "m1"),
                ),
                liveReplyId = replyId,
                generating = true,
                sessionId = "session",
            ),
        )
        var pos = 80
        while (pos < midTable3) {
            pos = (pos + 220).coerceAtMost(midTable3)
            val live = ChatMessage(
                replyId, ChatRole.Assistant,
                parts = prefixLive + ChatMessagePart.Text(endOfTable3.substring(0, pos)),
                createdAt = 200L, modelId = "m1",
                usage = TokenUsage(1000, pos / 2),
                stats = GenerationStats(requestCount = 8, modelTimeMs = 11000L),
            )
            compose.runOnIdle {
                state = state.copy(messages = ChatTimelineStore.upsertMessage(listOf(userMsg, checkpointMsg), live), liveReplyId = replyId, generating = true)
            }
            repeat(3) { step() }
        }
        repeat(40) { step() }
        compose.waitUntil(10_000) {
            Thread.sleep(4)
            step()
            compose.runOnUiThread {
                flatten(root.semanticsOwner.unmergedRootSemanticsNode).any { n ->
                    n.layoutInfo.isPlaced &&
                        n.config.getOrNull(SemanticsProperties.Text).orEmpty().let { texts ->
                            texts.any { it.text.contains("操作") } && texts.any { it.text.contains("同上，走工具") }
                        }
                }
            }
        }
        val beforeEnd = captureDiag("before_end")
        assertNotNull(beforeEnd.lastTableNodeId)
        val startHeight = beforeEnd.lastTableHeight!!

        // 云端 DisplayEnded 立刻把 generating 翻 false + flush 最后 3 行表格（HTTP reload 延迟 8 帧）
        val fullLive = ChatMessage(
            replyId, ChatRole.Assistant,
            parts = prefixLive + ChatMessagePart.Text(endOfTable3),
            createdAt = 200L, modelId = "m1",
            usage = TokenUsage(1000, 880),
            stats = GenerationStats(requestCount = 8, modelTimeMs = 12000L),
        )
        compose.runOnIdle {
            state = state.copy(messages = ChatTimelineStore.upsertMessage(listOf(userMsg, checkpointMsg), fullLive), liveReplyId = replyId, generating = false)
        }
        val waitFrames = mutableListOf<FrameDiag>()
        repeat(10) { i ->
            Thread.sleep(8)
            step()
            waitFrames += captureDiag("wait_f$i")
        }
        // 核心断言 1：等待期绝不冻结——表格高度在等待期内即已开始平滑增长
        assertTrue(
            "等待 HTTP reload 期间表格被冻结（start=$startHeight, max=${waitFrames.maxOf { it.lastTableHeight ?: 0 }}）",
            waitFrames.any { (it.lastTableHeight ?: 0) > startHeight },
        )

        // HTTP reload 完成 + writer.remove(replyId)（原位升格终态）
        val finalMsg = ChatMessage(
            replyId, ChatRole.Assistant,
            parts = prefixPersisted + ChatMessagePart.Text(endOfTable3),
            createdAt = 200L, modelId = "m1",
            usage = TokenUsage(1000, 880),
            stats = GenerationStats(requestCount = 8, modelTimeMs = 12000L),
        )
        compose.runOnIdle {
            state = state.copy(messages = listOf(userMsg, finalMsg), liveReplyId = null, generating = false)
        }
        val settleFrames = mutableListOf<FrameDiag>()
        repeat(20) { i ->
            Thread.sleep(8)
            step()
            settleFrames += captureDiag("settle_f$i")
        }
        val allFrames = listOf(beforeEnd) + waitFrames + settleFrames
        assertSmoothTableLifecycle(allFrames, expectedFinalHeight = 576)
    }

    // 回归 2：大厂同构 0ms 原位升格（commitLiveReply：liveReplyId=null + generating=false 同时带着最后 3 行表格落地），
    // ContentDelivery 不得因 allowNew=false 判 writer=null 1 帧砸出，必须经 Drain 平滑逐行吐完且零中间前缀污染缓存。
    @Test
    fun inPlacePromotionWithTrailingTableRowsDrainsSmoothlyWithoutSnapOrCachePollution() {
        val userMsg = ChatMessage("u1", ChatRole.User, listOf(ChatMessagePart.Text("完整报告")), createdAt = 100L)
        val prefixLive = multiToolPrefixParts(true)
        val prefixPersisted = multiToolPrefixParts(false)
        val replyId = "reply-inplace-drain"
        val checkpointMsg = ChatMessage(replyId, ChatRole.Assistant, prefixPersisted, createdAt = 200L, modelId = "m1")

        val endOfTable3 = finalReportMarkdown.indexOf("**最后一句话总结喵：**").let { finalReportMarkdown.substring(0, it).trimEnd() }
        val midTable3 = endOfTable3.indexOf("| 3MB 文件读取 |")
        mountSwitcher(
            ChatUiState(
                messages = ChatTimelineStore.upsertMessage(
                    listOf(userMsg, checkpointMsg),
                    ChatMessage(replyId, ChatRole.Assistant, prefixLive + ChatMessagePart.Text(endOfTable3.take(80)), createdAt = 200L, modelId = "m1"),
                ),
                liveReplyId = replyId,
                generating = true,
                sessionId = "session",
            ),
        )
        var pos = 80
        while (pos < midTable3) {
            pos = (pos + 220).coerceAtMost(midTable3)
            val live = ChatMessage(
                replyId, ChatRole.Assistant,
                parts = prefixLive + ChatMessagePart.Text(endOfTable3.substring(0, pos)),
                createdAt = 200L, modelId = "m1",
                usage = TokenUsage(1000, pos / 2),
                stats = GenerationStats(requestCount = 8, modelTimeMs = 11000L),
            )
            compose.runOnIdle {
                state = state.copy(messages = ChatTimelineStore.upsertMessage(listOf(userMsg, checkpointMsg), live), liveReplyId = replyId, generating = true)
            }
            repeat(3) { step() }
        }
        repeat(40) { step() }
        compose.waitUntil(10_000) {
            Thread.sleep(4)
            step()
            compose.runOnUiThread {
                flatten(root.semanticsOwner.unmergedRootSemanticsNode).any { n ->
                    n.layoutInfo.isPlaced &&
                        n.config.getOrNull(SemanticsProperties.Text).orEmpty().let { texts ->
                            texts.any { it.text.contains("操作") } && texts.any { it.text.contains("同上，走工具") }
                        }
                }
            }
        }
        val beforeCommit = captureDiag("before_commit")
        val partialPrefix = endOfTable3.substring(0, endOfTable3.indexOf("| 写 2MB 文本 |"))

        // 0ms 原位升格：同一帧 liveReplyId=null, generating=false, messages 含完整 3 行新表格 + 结尾
        val finalMsg = ChatMessage(
            replyId, ChatRole.Assistant,
            parts = prefixPersisted + ChatMessagePart.Text(endOfTable3),
            createdAt = 200L, finishedAt = 12500L, modelId = "m1",
            usage = TokenUsage(1000, 900),
            stats = GenerationStats(requestCount = 8, modelTimeMs = 12500L),
        )
        compose.runOnIdle {
            state = state.copy(messages = listOf(userMsg, finalMsg), liveReplyId = null, generating = false)
        }
        val frames = mutableListOf(beforeCommit)
        repeat(30) { i ->
            Thread.sleep(8)
            step()
            frames += captureDiag("drain_f$i")
        }
        assertSmoothTableLifecycle(frames, expectedFinalHeight = 576)
        // 核心断言：Drain 期间 sourceFinished=false，中间半截前缀绝不污染 MarkdownParseCache；终态完整文本入缓存
        assertNull("Drain 中间残缺前缀不应污染 MarkdownParseCache", MarkdownParseCache.get(partialPrefix, true))
        assertNotNull("终态完整 Markdown 应进入缓存", MarkdownParseCache.get(endOfTable3, true))
    }

    // 回归 3：LookaheadScope + pinUserMessage + 多历史 + 多工具 + 3 张表原位升格，零节点重建、零加载占位、最终完整呈现。
    @Test
    fun lookaheadPinUserMessageMultiToolThreeTablesInPlacePromotion() {
        val history = (1..6).map { i ->
            ChatMessage("h$i", if (i % 2 == 1) ChatRole.User else ChatRole.Assistant, listOf(ChatMessagePart.Text("历史消息 $i")), createdAt = i * 10L)
        }
        val userMsg = ChatMessage("u-new", ChatRole.User, listOf(ChatMessagePart.Text("跑一轮完整评测")), createdAt = 100L)
        val replyId = "reply-lookahead-pin"
        val prefixLive = multiToolPrefixParts(true)
        val prefixPersisted = multiToolPrefixParts(false)
        val checkpointMsg = ChatMessage(replyId, ChatRole.Assistant, prefixPersisted, createdAt = 200L, modelId = "m1")

        mountSwitcher(
            ChatUiState(messages = history, sessionId = "session", coldSessionRestore = true),
            topStagePin = true,
        )
        repeat(8) { step() }

        val cut = finalReportMarkdown.length - 80
        compose.runOnIdle {
            state = state.copy(
                messages = ChatTimelineStore.upsertMessage(
                    history + userMsg,
                    ChatMessage(replyId, ChatRole.Assistant, prefixLive + ChatMessagePart.Text(finalReportMarkdown.take(100)), createdAt = 200L, modelId = "m1"),
                ),
                sentMessageId = userMsg.id,
                liveReplyId = replyId,
                generating = true,
                coldSessionRestore = false,
            )
        }
        repeat(10) { step() }
        var pos = 100
        while (pos < cut) {
            pos = (pos + 220).coerceAtMost(cut)
            val live = ChatMessage(
                replyId, ChatRole.Assistant,
                parts = prefixLive + ChatMessagePart.Text(finalReportMarkdown.substring(0, pos)),
                createdAt = 200L, modelId = "m1",
                usage = TokenUsage(1000, pos / 2),
                stats = GenerationStats(requestCount = 8, modelTimeMs = 11000L),
            )
            compose.runOnIdle {
                state = state.copy(messages = ChatTimelineStore.upsertMessage(history + userMsg + checkpointMsg, live), liveReplyId = replyId, generating = true)
            }
            repeat(3) { step() }
        }
        repeat(35) { step() }
        compose.waitUntil(10_000) {
            Thread.sleep(4)
            step()
            val d = captureDiag("pin_wait")
            val cutDrained = compose.runOnUiThread {
                flatten(root.semanticsOwner.unmergedRootSemanticsNode).any { n ->
                    n.config.getOrNull(SemanticsProperties.Text).orEmpty().any { it.text.contains("原子，一次调") }
                }
            }
            d.lastTableHeight == 576 && cutDrained
        }
        val t0 = captureDiag("pin_t0")

        // 0ms 原位升格，带最后 80 字结尾
        val finalMsg = ChatMessage(
            replyId, ChatRole.Assistant,
            parts = prefixPersisted + ChatMessagePart.Text(finalReportMarkdown),
            createdAt = 200L, finishedAt = 12500L, modelId = "m1",
            usage = TokenUsage(1000, 900),
            stats = GenerationStats(requestCount = 8, modelTimeMs = 12500L),
        )
        compose.runOnIdle {
            state = state.copy(messages = history + userMsg + finalMsg, liveReplyId = null, generating = false)
        }
        val frames = mutableListOf(t0)
        repeat(30) { i ->
            Thread.sleep(8)
            step()
            frames += captureDiag("pin_f$i")
        }
        assertTrue("最终总结行未呈现", frames.last().hasFinalLine)
        assertSmoothTableLifecycle(frames, expectedFinalHeight = 576)
    }

    private fun assertSmoothTableLifecycle(frames: List<FrameDiag>, expectedFinalHeight: Int) {
        val baseId = frames.first().lastTableNodeId
        assertNotNull("基线帧必须存在表格节点", baseId)
        var prev = frames.first()
        for (f in frames.drop(1)) {
            assertFalse("帧 ${f.tag} 出现加载占位闪屏", f.hasLoadingText)
            assertEquals("帧 ${f.tag} 表格节点被销毁重建", baseId, f.lastTableNodeId)
            val strongDiff = tableCropStrongDiffPercent(prev, f)
            if (strongDiff != null) {
                assertTrue("帧 ${f.tag} 表格区域发生强像素闪变: $strongDiff%", strongDiff < 1.0)
            }
            prev = f
        }
        assertEquals("终态表格高度未完整落定", expectedFinalHeight, frames.last().lastTableHeight)
    }

    private data class FrameDiag(
        val tag: String,
        val hasLoadingText: Boolean,
        val hasFinalLine: Boolean,
        val lastTableNodeId: Int?,
        val lastTableTop: Float?,
        val lastTableLeft: Float?,
        val lastTableWidth: Int?,
        val lastTableHeight: Int?,
        val bitmap: Bitmap,
    )

    private fun captureDiag(tag: String): FrameDiag {
        val bmp = compose.onRoot().captureToImage().asAndroidBitmap()
        return compose.runOnUiThread {
            val tree = root.semanticsOwner.unmergedRootSemanticsNode
            val nodes = flatten(tree).filter { it.layoutInfo.isPlaced }.toList()
            val textNodes = nodes.filter { it.config.getOrNull(SemanticsProperties.Text) != null }
            val loading = textNodes.any { n ->
                n.config.getOrNull(SemanticsProperties.Text)?.any { it.text.contains("加载") } == true
            }
            val tableNodes = textNodes.filter { n ->
                val texts = n.config.getOrNull(SemanticsProperties.Text).orEmpty()
                texts.size >= 6 && texts.any { it.text.contains("操作") || it.text.contains("维度") || it.text.contains("文件") }
            }
            val lastTable = tableNodes.lastOrNull()
            val hasFinal = textNodes.any { n ->
                n.config.getOrNull(SemanticsProperties.Text).orEmpty().any { it.text.contains("工作区恢复干净") }
            }
            FrameDiag(
                tag = tag,
                hasLoadingText = loading,
                hasFinalLine = hasFinal,
                lastTableNodeId = lastTable?.id,
                lastTableTop = lastTable?.boundsInRoot?.top,
                lastTableLeft = lastTable?.boundsInRoot?.left,
                lastTableWidth = lastTable?.size?.width,
                lastTableHeight = lastTable?.size?.height,
                bitmap = bmp,
            )
        }
    }

    private fun tableCropStrongDiffPercent(a: FrameDiag, b: FrameDiag): Double? {
        val topA = a.lastTableTop?.toInt() ?: return null
        val topB = b.lastTableTop?.toInt() ?: return null
        val left = (a.lastTableLeft?.toInt() ?: 0).coerceAtLeast(0)
        val w = minOf(a.lastTableWidth ?: 0, b.lastTableWidth ?: 0, a.bitmap.width - left, b.bitmap.width - left)
        val h = minOf(
            a.lastTableHeight ?: 0,
            b.lastTableHeight ?: 0,
            a.bitmap.height - topA.coerceAtLeast(0),
            b.bitmap.height - topB.coerceAtLeast(0),
            200,
        )
        if (w <= 10 || h <= 10 || topA < 0 || topB < 0) return null
        val pa = IntArray(w * h)
        val pb = IntArray(w * h)
        a.bitmap.getPixels(pa, 0, w, left, topA, w, h)
        b.bitmap.getPixels(pb, 0, w, left, topB, w, h)
        var strongDiff = 0
        for (i in pa.indices) {
            if (pa[i] != pb[i]) {
                val dr = kotlin.math.abs(((pa[i] shr 16) and 0xFF) - ((pb[i] shr 16) and 0xFF))
                val dg = kotlin.math.abs(((pa[i] shr 8) and 0xFF) - ((pb[i] shr 8) and 0xFF))
                val db = kotlin.math.abs((pa[i] and 0xFF) - (pb[i] and 0xFF))
                if (maxOf(dr, dg, db) > 24) strongDiff++
            }
        }
        return strongDiff * 100.0 / pa.size
    }

    private fun step() {
        compose.runOnUiThread { Snapshot.sendApplyNotifications() }
        compose.mainClock.advanceTimeByFrame()
        compose.waitForIdle()
    }

    private fun flatten(node: SemanticsNode): Sequence<SemanticsNode> =
        sequenceOf(node) + node.children.asSequence().flatMap(::flatten)
}

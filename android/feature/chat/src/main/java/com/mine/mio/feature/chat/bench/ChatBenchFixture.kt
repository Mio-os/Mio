package com.mine.mio.feature.chat.bench

import android.graphics.Bitmap
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.testTagsAsResourceId
import androidx.compose.ui.unit.dp
import com.mine.mio.core.designsystem.component.LocalColdStartReady
import com.mine.mio.core.designsystem.component.MorphOverlayHost
import com.mine.mio.core.designsystem.component.MorphPopup
import com.mine.mio.core.designsystem.component.rememberAppPopoverState
import com.mine.mio.core.designsystem.theme.style.LocalStaticBlurredBackdrop
import com.mine.mio.core.designsystem.theme.style.LocalSurfaceEngine
import com.mine.mio.core.designsystem.theme.style.SurfaceSlot
import com.mine.mio.core.designsystem.theme.style.bakeStaticBlurredWallpaper
import com.mine.mio.core.designsystem.theme.style.mioShapes
import com.mine.mio.core.designsystem.theme.style.pageCanvasSurface
import com.mine.mio.core.designsystem.theme.style.rememberStaticBlurredBackdropState
import com.mine.mio.core.designsystem.theme.style.surface
import com.mine.mio.core.designsystem.theme.styleColors
import com.mine.mio.core.model.ChatMessage
import com.mine.mio.core.model.ChatMessagePart
import com.mine.mio.core.model.ChatRole
import com.mine.mio.core.model.ModelInfo
import com.mine.mio.feature.chat.composer.ModelChipMenu
import com.mine.mio.feature.chat.message.MessageDisplayConfig
import com.mine.mio.feature.chat.message.MessageGenerationState
import com.mine.mio.feature.chat.message.MessageList
import com.mine.mio.feature.chat.pipeline.PreparedMessage
import dev.chrisbanes.haze.hazeSource
import dev.chrisbanes.haze.rememberHazeState
import kotlinx.coroutines.delay

const val CHAT_BENCH_EXTRA_MODE = "mio_bench_mode"
const val CHAT_BENCH_MODE_SCROLL = "scroll"
const val CHAT_BENCH_MODE_STREAM = "stream"
const val CHAT_BENCH_MODE_POPOVER = "popover"
const val CHAT_BENCH_MODEL_CHIP_TAG = "mio_bench_model_chip"
const val CHAT_BENCH_MORPH_TRIGGER_TAG = "mio_bench_morph_trigger"

private const val BenchTurnsCount = 40
private const val BenchStreamChunkChars = 24
private const val BenchStreamTickMillis = 32L
private const val BenchBackdropBlurPx = 48f
private val BenchZeroPadding = PaddingValues(0.dp)
private val BenchPopoverTopPadding = 24.dp
private val BenchPopoverRowGap = 16.dp
private val BenchPopoverTriggerPaddingH = 16.dp
private val BenchPopoverTriggerPaddingV = 10.dp
private val BenchPopoverCorner = 20.dp
private val BenchPopoverMenuWidth = 224.dp
private val BenchPopoverItemPaddingH = 16.dp
private val BenchPopoverItemPaddingV = 12.dp
private val BenchPopoverMenuOptions = listOf("对话视图", "轨迹视图", "统计视图", "工作目录")

/**
 * 确定性离线重型聊天压测语料（供 Macrobenchmark 与 Compose 布局回归测试共用）：
 * 覆盖单消息多批次工具输出（Text→Tool→Text）、万字长 Markdown、代码块、表格与摘要卡。
 */
fun buildBenchSessionMessages(turns: Int = BenchTurnsCount): List<ChatMessage> {
    val out = ArrayList<ChatMessage>(turns * 2 + 1)
    var ts = 1_735_000_000_000L
    out += ChatMessage(
        id = "bench-summary-0",
        role = ChatRole.Assistant,
        parts = listOf(
            ChatMessagePart.Summary(
                content = "前置上下文已压缩：包含多轮源码审计、渲染管线定位与表格数据汇总。",
                foldedFromId = "bench-old-1",
                foldedToId = "bench-old-40",
                createdAt = ts,
            ),
        ),
        createdAt = ts,
    )
    for (turn in 1..turns) {
        ts += 1_000L
        out += ChatMessage(
            id = "bench-u-$turn",
            role = ChatRole.User,
            parts = listOf(
                ChatMessagePart.Text("第 $turn 轮请求：请检查渲染性能、长表格布局与流式跟底状态，并给出修改方案。"),
            ),
            createdAt = ts,
        )
        ts += 1_500L
        val parts = when {
            turn % 5 == 0 -> listOf(
                ChatMessagePart.Thinking("先梳理模块边界并检查长 Markdown 渲染耗时。", createdAt = ts - 400L, finishedAt = ts - 200L),
                ChatMessagePart.Text(buildLongMarkdownBody(turn)),
            )
            turn % 2 == 0 -> listOf(
                ChatMessagePart.Thinking("读取关键源码并对比不同实现。", createdAt = ts - 500L, finishedAt = ts - 300L),
                ChatMessagePart.Text("第 $turn 轮第一批分析：先定位热点路径与状态订阅范围。"),
                ChatMessagePart.Tool(
                    name = "read_file",
                    content = "ok: MessageList.kt (447 lines)",
                    arguments = """{"path":"MessageList.kt"}""",
                ),
                ChatMessagePart.Text("第 $turn 轮第二批分析：已核对列表键与渲染层隔离，下面给出最小改动清单。"),
                ChatMessagePart.Tool(
                    name = "grep",
                    content = "matched 4 references",
                    arguments = """{"query":"ChatTimelineRow"}""",
                ),
                ChatMessagePart.Text("第 $turn 轮结论：采用原生平铺积木行即可消除估算高度漂移。"),
            )
            else -> listOf(
                ChatMessagePart.Text("第 $turn 轮回复：已验证基础布局与静态模糊壁纸采样，状态保持稳定。"),
            )
        }
        out += ChatMessage(
            id = "bench-a-$turn",
            role = ChatRole.Assistant,
            parts = parts,
            createdAt = ts,
            finishedAt = ts + 800L,
        )
    }
    return out
}

private fun buildLongMarkdownBody(turn: Int): String = buildString {
    appendLine("## 第 $turn 轮深度性能剖析报告")
    appendLine()
    for (p in 1..6) {
        appendLine("第 $p 段正文：在高刷新率（120Hz）场景下，单帧预算仅有 8.33ms。任何主线程 O(N) 集合深度比对、测量期反向状态写入或每帧重录多个 RenderNode，都会直接推高 P95/P99 帧耗时。")
        appendLine()
    }
    appendLine("```kotlin")
    appendLine("data class ChatTimelineSnapshot(")
    appendLine("    val revision: Long,")
    appendLine("    val rows: List<ChatTimelineRow>,")
    appendLine(")")
    appendLine("```")
    appendLine()
    appendLine("| 指标项 | 改前耗时 | 目标预算 | 状态 |")
    appendLine("| --- | --- | --- | --- |")
    for (r in 1..8) {
        appendLine("| 维度 #$r | ${12 + r}.4 ms | <= 8.3 ms | 优化中 |")
    }
    appendLine()
    for (p in 7..12) {
        appendLine("第 $p 段补充结论：将长文拆分为原生 LazyColumn 连续展示项后，首可见项锚点直接贴近当前阅读段落，向上回翻测量新块时零高度漂移。")
        appendLine()
    }
}

private val BenchStreamTargetText: String = buildString {
    appendLine("### 实时流式压测输出")
    appendLine()
    repeat(18) { idx ->
        appendLine("流式段落 #${idx + 1}：按 32ms 节拍持续追加字符，验证主线程零锁争用、历史气泡零重组以及底锚跟底平滑度。")
    }
}

/**
 * 确定性离线模型选择菜单语料：5 个提供商共 16 个模型（总条目含段头 21 项，跨过 LazyListThreshold），
 * 用于 BaselineProfile 采集 ModelSelectMenu 与品牌图标渲染热路径。
 */
fun buildBenchPopoverModels(): List<ModelInfo> = listOf(
    ModelInfo(id = "bench-openai-1", wireId = "gpt-4o", name = "GPT-4o", providerId = "p-openai", providerName = "OpenAI"),
    ModelInfo(id = "bench-openai-2", wireId = "gpt-4.1", name = "GPT-4.1", providerId = "p-openai", providerName = "OpenAI"),
    ModelInfo(id = "bench-openai-3", wireId = "o3-mini", name = "o3-mini", providerId = "p-openai", providerName = "OpenAI"),
    ModelInfo(id = "bench-openai-4", wireId = "o4-mini", name = "o4-mini", providerId = "p-openai", providerName = "OpenAI"),
    ModelInfo(id = "bench-anthropic-1", wireId = "claude-sonnet-4-20250514", name = "Claude Sonnet 4", providerId = "p-anthropic", providerName = "Anthropic"),
    ModelInfo(id = "bench-anthropic-2", wireId = "claude-3-7-sonnet", name = "Claude 3.7 Sonnet", providerId = "p-anthropic", providerName = "Anthropic"),
    ModelInfo(id = "bench-anthropic-3", wireId = "claude-3-5-haiku", name = "Claude 3.5 Haiku", providerId = "p-anthropic", providerName = "Anthropic"),
    ModelInfo(id = "bench-google-1", wireId = "gemini-2.5-pro", name = "Gemini 2.5 Pro", providerId = "p-google", providerName = "Google"),
    ModelInfo(id = "bench-google-2", wireId = "gemini-2.5-flash", name = "Gemini 2.5 Flash", providerId = "p-google", providerName = "Google"),
    ModelInfo(id = "bench-google-3", wireId = "gemini-2.0-flash", name = "Gemini 2.0 Flash", providerId = "p-google", providerName = "Google"),
    ModelInfo(id = "bench-deepseek-1", wireId = "deepseek-chat", name = "DeepSeek Chat", providerId = "p-deepseek", providerName = "DeepSeek"),
    ModelInfo(id = "bench-deepseek-2", wireId = "deepseek-reasoner", name = "DeepSeek Reasoner", providerId = "p-deepseek", providerName = "DeepSeek"),
    ModelInfo(id = "bench-deepseek-3", wireId = "deepseek-v3", name = "DeepSeek V3", providerId = "p-deepseek", providerName = "DeepSeek"),
    ModelInfo(id = "bench-moonshot-1", wireId = "moonshot-v1-128k", name = "Moonshot v1 128K", providerId = "p-moonshot", providerName = "Moonshot"),
    ModelInfo(id = "bench-moonshot-2", wireId = "kimi-k2", name = "Kimi K2", providerId = "p-moonshot", providerName = "Moonshot"),
    ModelInfo(id = "bench-moonshot-3", wireId = "kimi-latest", name = "Kimi Latest", providerId = "p-moonshot", providerName = "Moonshot"),
)

/**
 * 仅 Debug / Profileable 基准构建可进入的离线压测宿主：不依赖 Rust/网络，首帧即满载重型消息、浮层或预模糊毛玻璃壁纸。
 */
@Composable
fun ChatBenchHost(
    mode: String,
    modifier: Modifier = Modifier,
) {
    val onColdStartReady = LocalColdStartReady.current
    val backdropState = rememberStaticBlurredBackdropState()
    val baseColor = LocalSurfaceEngine.current.pageCanvasColor()
    val accentColor = MaterialTheme.styleColors.colorScheme.primary
    val syntheticWallpaper = remember(baseColor, accentColor) {
        createSyntheticWallpaperBitmap(baseColor.toArgb(), accentColor.toArgb())
    }
    LaunchedEffect(Unit) {
        onColdStartReady?.invoke()
    }

    Box(
        modifier = modifier
            .fillMaxSize()
            .onSizeChanged { size ->
                if (size.width > 0 && size.height > 0 && backdropState.sizePx != size) {
                    backdropState.updateBounds(Offset.Zero, size)
                    val baked = bakeStaticBlurredWallpaper(
                        sourceBitmap = syntheticWallpaper,
                        viewportWidthPx = size.width,
                        viewportHeightPx = size.height,
                        baseColor = baseColor,
                        imageOpacity = 0.85f,
                        blurRadiusPx = BenchBackdropBlurPx,
                    )
                    backdropState.setPreBlurredImage(baked, baseColor)
                }
            },
    ) {
        CompositionLocalProvider(LocalStaticBlurredBackdrop provides backdropState) {
            if (mode == CHAT_BENCH_MODE_POPOVER) {
                ChatBenchPopoverContent()
            } else {
                ChatBenchMessageListContent(mode = mode)
            }
        }
    }
}

@Composable
private fun ChatBenchMessageListContent(mode: String) {
    val baseMessages = remember { buildBenchSessionMessages() }
    var messages by remember { mutableStateOf(baseMessages) }
    var generating by remember { mutableStateOf(mode == CHAT_BENCH_MODE_STREAM) }
    val preparedMap = remember(messages) {
        messages.associate { msg ->
            msg.id to PreparedMessage.plain(msg, markdownEnabled = true, latexEnabled = false)
        }
    }
    LaunchedEffect(mode) {
        if (mode != CHAT_BENCH_MODE_STREAM) return@LaunchedEffect
        val liveId = "bench-live-stream"
        var cursor = 0
        while (cursor < BenchStreamTargetText.length) {
            cursor = (cursor + BenchStreamChunkChars).coerceAtMost(BenchStreamTargetText.length)
            val liveMsg = ChatMessage(
                id = liveId,
                role = ChatRole.Assistant,
                parts = listOf(ChatMessagePart.Text(BenchStreamTargetText.substring(0, cursor))),
                createdAt = 1_735_100_000_000L,
            )
            messages = baseMessages + liveMsg
            delay(BenchStreamTickMillis)
        }
        generating = false
    }
    MessageList(
        messages = messages,
        preparedMessages = preparedMap,
        generation = MessageGenerationState(generating = generating),
        innerPadding = BenchZeroPadding,
        config = MessageDisplayConfig(markdownEnabled = true, latexEnabled = false, messageBubble = true),
        sessionId = "bench-$mode",
        instanceKey = "bench-$mode",
        restoreCold = true,
    )
}

@OptIn(ExperimentalComposeUiApi::class)
@Composable
private fun ChatBenchPopoverContent() {
    val models = remember { buildBenchPopoverModels() }
    var currentModelId by remember { mutableStateOf(models.first().id) }
    var selectedOption by remember { mutableStateOf(BenchPopoverMenuOptions.first()) }
    val currentModel = remember(models, currentModelId) {
        models.firstOrNull { it.id == currentModelId } ?: models.first()
    }
    val morphState = rememberAppPopoverState()
    val hazeState = rememberHazeState()
    val engine = LocalSurfaceEngine.current
    val surfaceStyle = engine.surface(SurfaceSlot.Composer, hazeState)
    val pillShape = MaterialTheme.mioShapes.pill
    val canvasColor = engine.pageCanvasColor()

    MorphOverlayHost(
        modifier = Modifier
            .fillMaxSize()
            .semantics { testTagsAsResourceId = true },
    ) {
        Box(modifier = Modifier.fillMaxSize()) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .hazeSource(hazeState)
                    .surface(pageCanvasSurface(canvasColor), RectangleShape),
            )
            Row(
                modifier = Modifier
                    .align(Alignment.TopCenter)
                    .statusBarsPadding()
                    .padding(top = BenchPopoverTopPadding),
                horizontalArrangement = Arrangement.spacedBy(BenchPopoverRowGap),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                ModelChipMenu(
                    modelName = currentModel.wireId,
                    models = models,
                    currentModelId = currentModelId,
                    onSelect = { currentModelId = it },
                    hazeState = hazeState,
                    modifier = Modifier.testTag(CHAT_BENCH_MODEL_CHIP_TAG),
                )
                MorphPopup(
                    state = morphState,
                    cornerRadius = BenchPopoverCorner,
                    surfaceStyle = surfaceStyle,
                    hazeState = hazeState,
                    anchor = {
                        Box(
                            modifier = Modifier
                                .surface(engine.surface(SurfaceSlot.Pill, hazeState), pillShape)
                                .clip(pillShape)
                                .clickable(onClick = morphState::toggle)
                                .testTag(CHAT_BENCH_MORPH_TRIGGER_TAG),
                        ) {
                            Text(
                                text = selectedOption,
                                style = MaterialTheme.typography.labelLarge,
                                color = MaterialTheme.styleColors.colorScheme.onSurface,
                                modifier = Modifier.padding(
                                    horizontal = BenchPopoverTriggerPaddingH,
                                    vertical = BenchPopoverTriggerPaddingV,
                                ),
                            )
                        }
                    },
                ) {
                    Column(modifier = Modifier.width(BenchPopoverMenuWidth)) {
                        BenchPopoverMenuOptions.forEach { option ->
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clickable {
                                        selectedOption = option
                                        morphState.dismiss()
                                    }
                                    .padding(
                                        horizontal = BenchPopoverItemPaddingH,
                                        vertical = BenchPopoverItemPaddingV,
                                    ),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Text(
                                    text = option,
                                    style = MaterialTheme.typography.bodyLarge,
                                    color = MaterialTheme.styleColors.colorScheme.onSurface,
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

private fun createSyntheticWallpaperBitmap(baseArgb: Int, accentArgb: Int): Bitmap {
    val bmp = Bitmap.createBitmap(64, 128, Bitmap.Config.ARGB_8888)
    for (y in 0 until 128) {
        val ratio = y / 127f
        val r = (android.graphics.Color.red(baseArgb) * (1f - ratio) + android.graphics.Color.red(accentArgb) * ratio).toInt()
        val g = (android.graphics.Color.green(baseArgb) * (1f - ratio) + android.graphics.Color.green(accentArgb) * ratio).toInt()
        val b = (android.graphics.Color.blue(baseArgb) * (1f - ratio) + android.graphics.Color.blue(accentArgb) * ratio).toInt()
        val argb = android.graphics.Color.rgb(r, g, b)
        for (x in 0 until 64) {
            bmp.setPixel(x, y, argb)
        }
    }
    return bmp
}

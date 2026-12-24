package com.mine.mio.feature.chat.bench

import android.graphics.Bitmap
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import com.mine.mio.core.designsystem.component.LocalColdStartReady
import com.mine.mio.core.designsystem.theme.style.LocalStaticBlurredBackdrop
import com.mine.mio.core.designsystem.theme.style.bakeStaticBlurredWallpaper
import com.mine.mio.core.designsystem.theme.style.rememberStaticBlurredBackdropState
import com.mine.mio.core.model.ChatMessage
import com.mine.mio.core.model.ChatMessagePart
import com.mine.mio.core.model.ChatRole
import com.mine.mio.feature.chat.message.MessageDisplayConfig
import com.mine.mio.feature.chat.message.MessageGenerationState
import com.mine.mio.feature.chat.message.MessageList
import com.mine.mio.feature.chat.pipeline.PreparedMessage
import kotlinx.coroutines.delay

const val CHAT_BENCH_EXTRA_MODE = "mio_bench_mode"
const val CHAT_BENCH_MODE_SCROLL = "scroll"
const val CHAT_BENCH_MODE_STREAM = "stream"

private const val BenchTurnsCount = 40
private const val BenchStreamChunkChars = 24
private const val BenchStreamTickMillis = 32L
private const val BenchBackdropBlurPx = 48f
private val BenchZeroPadding = PaddingValues(0.dp)
private val BenchWallpaperBaseColor = Color(0xFF141824)
private val BenchWallpaperAccentColor = Color(0xFF2B4C7E)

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
 * 仅 Debug / Profileable 基准构建可进入的离线压测宿主：不依赖 Rust/网络，首帧即满载重型消息与预模糊毛玻璃壁纸。
 */
@Composable
fun ChatBenchHost(
    mode: String,
    modifier: Modifier = Modifier,
) {
    val onColdStartReady = LocalColdStartReady.current
    val baseMessages = remember { buildBenchSessionMessages() }
    var messages by remember { mutableStateOf(baseMessages) }
    var generating by remember { mutableStateOf(mode == CHAT_BENCH_MODE_STREAM) }
    val preparedMap = remember(messages) {
        messages.associate { msg ->
            msg.id to PreparedMessage.plain(msg, markdownEnabled = true, latexEnabled = false)
        }
    }

    val backdropState = rememberStaticBlurredBackdropState()
    val syntheticWallpaper = remember { createSyntheticWallpaperBitmap() }
    LaunchedEffect(Unit) {
        onColdStartReady?.invoke()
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
                        baseColor = BenchWallpaperBaseColor,
                        imageOpacity = 0.85f,
                        blurRadiusPx = BenchBackdropBlurPx,
                    )
                    backdropState.setPreBlurredImage(baked, BenchWallpaperBaseColor)
                }
            },
    ) {
        CompositionLocalProvider(LocalStaticBlurredBackdrop provides backdropState) {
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
    }
}

private fun createSyntheticWallpaperBitmap(): Bitmap {
    val bmp = Bitmap.createBitmap(64, 128, Bitmap.Config.ARGB_8888)
    val c1 = android.graphics.Color.rgb(20, 24, 36)
    val c2 = android.graphics.Color.rgb(43, 76, 126)
    for (y in 0 until 128) {
        val ratio = y / 127f
        val r = (android.graphics.Color.red(c1) * (1f - ratio) + android.graphics.Color.red(c2) * ratio).toInt()
        val g = (android.graphics.Color.green(c1) * (1f - ratio) + android.graphics.Color.green(c2) * ratio).toInt()
        val b = (android.graphics.Color.blue(c1) * (1f - ratio) + android.graphics.Color.blue(c2) * ratio).toInt()
        val argb = android.graphics.Color.rgb(r, g, b)
        for (x in 0 until 64) {
            bmp.setPixel(x, y, argb)
        }
    }
    return bmp
}

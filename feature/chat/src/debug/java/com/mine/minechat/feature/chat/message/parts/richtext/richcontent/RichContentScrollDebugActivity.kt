package com.mine.minechat.feature.chat.message.parts.richtext.richcontent

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.mine.minechat.core.designsystem.theme.MineChatTheme
import kotlinx.coroutines.delay

/**
 * 富内容**快滑取证 Activity**（台账 T8b，debug-only 不进 release）：真组件装配——真宿主
 * （[RichContentHost]）+ 真协调器 + 真快照卡，合成「100 图 + 25 长文」混排会话（源码确定性
 * ⇒ 首跑暖仓、后续启动全缓存命中 = §5.20「老会话回看」口径）。全 Ready 后打
 * `SCROLL_DEBUG_READY` 标记，驱动侧 adb 甩滑 + `dumpsys gfxinfo framestats` 取帧数据。
 *
 * 口径（记 §5.20 回填）：量的是**消息列表层等效负载**（真快照卡 + 真管线 + 真 LazyColumn），
 * 宿主为 debug 直装非全 ChatScreen——掉帧若发生必在此层，完整聊天壳的额外开销另属 T8b 外。
 */
class RichContentScrollDebugActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent {
            MineChatTheme {
                RichScrollDebugContent()
            }
        }
    }
}

/** 会话条目（确定性合成）：长文（混排）或富内容块（mermaid/html）。 */
private sealed interface ScrollEntry {
    val key: String

    data class LongText(override val key: String, val text: String) : ScrollEntry
    data class Rich(override val key: String, val blockId: RichBlockId, val language: String, val source: String) : ScrollEntry
}

/** 100 富块（70 mermaid + 30 html）+ 25 长文，交错排布 = 快滑 + 混排双专项一体。 */
private val SESSION: List<ScrollEntry> = buildList {
    for (i in 1..125) {
        when {
            i % 5 == 0 -> add(
                ScrollEntry.LongText(
                    key = "text-$i",
                    text = buildString {
                        repeat(6) { p ->
                            append("第 $i 段第 ${p + 1} 句：嵌套滚动混排取证行文——图卡与长文交替，滚动负载贴近真实长会话回看场景。")
                        }
                    },
                ),
            )
            i % 3 != 0 -> add(
                ScrollEntry.Rich(
                    key = "mermaid-$i",
                    blockId = RichBlockId(messageId = "scroll-debug", partIndex = 0, ordinal = i),
                    language = "mermaid",
                    source = "graph TD\nn${i}a[节点 $i] --> n${i}b[产出 $i]\nn${i}b --> n${i}c[校验 $i]",
                ),
            )
            else -> add(
                ScrollEntry.Rich(
                    key = "html-$i",
                    blockId = RichBlockId(messageId = "scroll-debug", partIndex = 0, ordinal = i),
                    language = "html",
                    source = """
                        <!DOCTYPE html><html><head><meta charset="utf-8"><style>
                        body{margin:0;font-family:sans-serif;background:#fef7ff;}
                        .bar{height:14px;background:#6750A4;border-radius:7px;width:${(i * 7) % 90 + 10}%;}
                        h3{color:#6750A4;margin:8px 0;}
                        </style></head><body><div style="padding:12px">
                        <h3>状态面板 $i</h3><div class="bar"></div><p>HP ${100 - i % 60}%</p><p>MP ${i % 80 + 10}%</p>
                        </div></body></html>
                    """.trimIndent(),
                ),
            )
        }
    }
}

@Composable
private fun RichScrollDebugContent() {
    val context = LocalContext.current
    val host = remember { RichContentHost(context) }
    var allReady by remember { mutableStateOf(false) }
    var readyCount by remember { mutableStateOf(0) }
    val isDark = androidx.compose.foundation.isSystemInDarkTheme()
    // 宽度对齐卡内实测（卡 = padding(16.dp) 内 BoxWithConstraints 实测宽）——预热与卡片同一
    // revision ⇒ 滚入即缓存命中零重渲。LazyColumn 只组合可见卡（懒），预热必须显式 request 全量。
    androidx.compose.foundation.layout.Box(Modifier.fillMaxSize()) {
        androidx.compose.foundation.layout.BoxWithConstraints(Modifier.fillMaxSize()) {
            val density = androidx.compose.ui.platform.LocalDensity.current
            val cardWidthPx = renderWidthBucket(with(density) { (maxWidth - 32.dp).toPx() }.toInt())
        LaunchedEffect(host, cardWidthPx, isDark) {
            val rich = SESSION.filterIsInstance<ScrollEntry.Rich>()
            rich.forEach { entry ->
                host.coordinator.request(
                    RichRenderSpec(
                        id = entry.blockId,
                        language = entry.language,
                        source = entry.source,
                        widthPx = cardWidthPx,
                        themeStamp = if (isDark) "dark" else "light",
                    ),
                )
            }
            while (true) {
                readyCount = rich.count { host.coordinator.stateFor(it.blockId).value is RichBlockState.Ready }
                if (readyCount == rich.size) {
                    allReady = true
                    println("SCROLL_DEBUG_READY blocks=${rich.size}")
                    break
                }
                delay(500)
            }
        }
        CompositionLocalProvider(
            LocalRichContentCoordinator provides host.coordinator,
            LocalRichContentActivator provides host::requestActivation,
        ) {
            LazyColumn(Modifier.fillMaxSize()) {
                items(SESSION, key = { it.key }) { entry ->
                    when (entry) {
                        is ScrollEntry.LongText -> Text(
                            text = entry.text,
                            style = MaterialTheme.typography.bodyMedium,
                            modifier = Modifier.fillMaxWidth().padding(16.dp),
                        )
                        is ScrollEntry.Rich -> RichContentBlockCard(
                            blockId = entry.blockId,
                            language = entry.language,
                            code = entry.source,
                            modifier = Modifier.fillMaxWidth().padding(16.dp),
                        )
                    }
                }
            }
        }
    }
        if (!allReady) {
            Text(
                text = "暖仓中 $readyCount/100…（首跑约 1-2 分钟）",
                style = MaterialTheme.typography.labelSmall,
                modifier = Modifier.padding(12.dp),
            )
        }
    }
    RichContentActivationLayer(host = host)
}

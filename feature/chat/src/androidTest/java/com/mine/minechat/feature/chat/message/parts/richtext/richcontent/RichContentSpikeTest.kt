package com.mine.minechat.feature.chat.message.parts.richtext.richcontent

import android.os.SystemClock
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.mine.minechat.core.designsystem.theme.MineChatTheme
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.util.UUID

/**
 * 富内容 **M1 真机 spike 验收**（分家台账 T8，方案 §5.20）：延迟冷/温、渲染进程崩溃恢复、
 * 流式多图落定换卡三专项。快滑掉帧 P95 / 长会话内存 = **T8b Macrobenchmark 专项**（台账另立行）。
 *
 * - 冷/温口径：冷 = 新源（UUID 源 ⇒ 仓必空）卡组合 → Ready 面露出（壳加载 + 3.4MB JS 首解析 +
 *   渲染 + 仓落盘全链）；温 = 新块同源（同缓存键 ⇒ 仓命中零 WebView）。激活 = 展开钮点按 →
 *   激活层挂载（含组合 + AndroidView 装载；**不含 Chromium 首帧绘制**——A 类 SVG 直载无重渲
 *   计算，差异 ≈ 1-2 帧，口径记 §5.20 回填）。
 * - 崩溃恢复：块 1 Ready 后打印 `SPIKE|CRASH_ARMED` 并睡 30s——**驱动侧（adb）在此窗口内杀
 *   sandboxed 渲染子进程**；醒后块 2（新源 = 新代次）必须经重建实例再 Ready。若首恢复渲染撞上
 *   死实例（回调迟到）已降级定格——块 3（新代次）再验，两连败才算真失败。生产真机 shell
 *   无权杀隔离 uid 子进程时本项退化为「未实测」由驱动侧记录，不算测试失败。
 * - 流式多图：三卡同会话、源增长两拍（settle 去抖 ⇒ 增长期不入队）→ 落定后三快照齐 Ready
 *   （换卡结构完整性；观感顺滑度归 T8b 帧级取证）。
 */
@RunWith(AndroidJUnit4::class)
class RichContentSpikeTest {

    @get:Rule
    val compose = createComposeRule()

    private val res get() = InstrumentationRegistry.getInstrumentation().targetContext.resources

    @Test
    fun 渲染与激活延迟冷温实测() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val host = RichContentHost(context)
        val expand = res.getString(com.mine.minechat.feature.chat.R.string.chat_rich_expand)
        val close = res.getString(com.mine.minechat.feature.chat.R.string.chat_rich_close)
        val unique = UUID.randomUUID().toString().take(8)
        val source = "graph TD\nS$unique[开始] --> E$unique[结束]"

        // 单次 setContent（测试规则限一次）：可变块标识驱动换卡 = 新 blockId ⇒ 新 spec ⇒ 卡内效应重启
        var messageId by mutableStateOf("spike-cold-$unique")
        compose.setContent {
            MineChatTheme {
                CompositionLocalProvider(
                    LocalRichContentCoordinator provides host.coordinator,
                    LocalRichContentActivator provides host::requestActivation,
                ) {
                    RichContentBlockCard(
                        blockId = RichBlockId(messageId = messageId, partIndex = 0, ordinal = 0),
                        language = "mermaid",
                        code = source,
                        modifier = Modifier.fillMaxWidth().padding(16.dp),
                    )
                }
                RichContentActivationLayer(host = host)
            }
        }

        // 冷：UUID 源 ⇒ 仓必空，全链（壳加载 + JS 首解析 + 渲染 + 落盘）
        val t0 = SystemClock.elapsedRealtime()
        compose.waitUntil(timeoutMillis = 60_000) {
            compose.onAllNodesWithContentDescription(expand).fetchSemanticsNodes().isNotEmpty()
        }
        val cold = SystemClock.elapsedRealtime() - t0

        // 激活：展开钮 → 层挂载（口径见类 KDoc）
        val t1 = SystemClock.elapsedRealtime()
        compose.onNodeWithContentDescription(expand).performClick()
        compose.waitUntil(timeoutMillis = 10_000) {
            compose.onAllNodesWithContentDescription(close).fetchSemanticsNodes().isNotEmpty()
        }
        val activation = SystemClock.elapsedRealtime() - t1
        compose.onNodeWithContentDescription(close).performClick()
        compose.waitUntil(timeoutMillis = 10_000) {
            compose.onAllNodesWithContentDescription(close).fetchSemanticsNodes().isEmpty()
        }

        // 温：换块标识 = 新 blockId 同源（同缓存键）⇒ 仓命中零 WebView
        messageId = "spike-warm-$unique"
        val t2 = SystemClock.elapsedRealtime()
        compose.waitUntil(timeoutMillis = 10_000) {
            compose.onAllNodesWithContentDescription(expand).fetchSemanticsNodes().isNotEmpty()
        }
        val warm = SystemClock.elapsedRealtime() - t2

        println("SPIKE|render_cold=${cold}ms|render_warm=${warm}ms|activation=${activation}ms")
        assertTrue("冷渲染超兜底（${cold}ms）", cold in 1..60_000)
        assertTrue("温渲染应秒级（${warm}ms）", warm < 5_000)
        assertTrue("激活挂载应秒级（${activation}ms）", activation < 5_000)
    }

    @Test
    fun 渲染进程崩溃后重建可恢复() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val host = RichContentHost(context)
        val expand = res.getString(com.mine.minechat.feature.chat.R.string.chat_rich_expand)
        val unique = UUID.randomUUID().toString().take(8)

        var messageId by mutableStateOf("spike-crash1-$unique")
        var source by mutableStateOf("graph TD\nA$unique[源] --> B$unique[汇]")
        compose.setContent {
            MineChatTheme {
                CompositionLocalProvider(
                    LocalRichContentCoordinator provides host.coordinator,
                    LocalRichContentActivator provides host::requestActivation,
                ) {
                    RichContentBlockCard(
                        blockId = RichBlockId(messageId = messageId, partIndex = 0, ordinal = 0),
                        language = "mermaid",
                        code = source,
                        modifier = Modifier.fillMaxWidth().padding(16.dp),
                    )
                }
            }
        }

        // 块 1：正常渲染到 Ready（渲染子进程已起）
        compose.waitUntil(timeoutMillis = 60_000) {
            compose.onAllNodesWithContentDescription(expand).fetchSemanticsNodes().isNotEmpty()
        }
        println("SPIKE|CRASH_ARMED=$unique")

        // 驱动侧窗口：外杀 sandboxed 渲染子进程（见类 KDoc；杀不进 = 本项退化为未实测）
        Thread.sleep(30_000)

        // 块 2：新块 + 新源 = 新代次——崩溃已被宿主处理后应经重建实例再 Ready
        messageId = "spike-crash2-$unique"
        source = "graph TD\nC$unique[重建] --> D$unique[恢复]"
        val recovered2 = try {
            compose.waitUntil(timeoutMillis = 20_000) {
                compose.onAllNodesWithContentDescription(expand).fetchSemanticsNodes().isNotEmpty()
            }
            true
        } catch (e: AssertionError) {
            false
        }
        if (!recovered2) {
            // 首恢复渲染撞死实例（回调迟到）：15s 截止降级定格——块 3 新代次再验（两连败 = 真失败）
            messageId = "spike-crash3-$unique"
            source = "graph TD\nE$unique[二验] --> F$unique[复燃]"
            compose.waitUntil(timeoutMillis = 60_000) {
                compose.onAllNodesWithContentDescription(expand).fetchSemanticsNodes().isNotEmpty()
            }
        }
        println("SPIKE|CRASH_RECOVERED=$unique|direct=${recovered2}")
    }

    @Test
    fun 流式多图落定换卡结构完整() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val host = RichContentHost(context)
        val expand = res.getString(com.mine.minechat.feature.chat.R.string.chat_rich_expand)
        val unique = UUID.randomUUID().toString().take(8)

        var code1 by mutableStateOf("graph TD\nA$unique --> B$unique")
        var code2 by mutableStateOf("graph LR\nC$unique --> D$unique")
        var code3 by mutableStateOf("graph TD\nE$unique --> F$unique")

        compose.setContent {
            MineChatTheme {
                CompositionLocalProvider(
                    LocalRichContentCoordinator provides host.coordinator,
                    LocalRichContentActivator provides host::requestActivation,
                ) {
                    Column {
                        RichContentBlockCard(
                            blockId = RichBlockId(messageId = "spike-stream-$unique", partIndex = 0, ordinal = 0),
                            language = "mermaid",
                            code = code1,
                            modifier = Modifier.fillMaxWidth().padding(16.dp),
                        )
                        RichContentBlockCard(
                            blockId = RichBlockId(messageId = "spike-stream-$unique", partIndex = 0, ordinal = 1),
                            language = "mermaid",
                            code = code2,
                            modifier = Modifier.fillMaxWidth().padding(16.dp),
                        )
                        RichContentBlockCard(
                            blockId = RichBlockId(messageId = "spike-stream-$unique", partIndex = 0, ordinal = 2),
                            language = "mermaid",
                            code = code3,
                            modifier = Modifier.fillMaxWidth().padding(16.dp),
                        )
                    }
                }
            }
        }

        // 流式两拍：增长期内 settle 去抖 ⇒ 永不入队（快照不闪现），源码卡照常增长
        Thread.sleep(120)
        code1 = "graph TD\nA$unique --> B$unique\nB$unique --> G$unique"
        code2 = "graph LR\nC$unique --> D$unique\nD$unique --> H$unique"
        code3 = "graph TD\nE$unique --> F$unique\nF$unique --> I$unique"
        Thread.sleep(120)
        code1 += "\nG$unique --> J$unique"
        code2 += "\nH$unique --> K$unique"
        code3 += "\nI$unique --> L$unique"

        // 落定：三块齐 Ready（同源同宽 = 各自代次，串行渲染）
        compose.waitUntil(timeoutMillis = 60_000) {
            compose.onAllNodesWithContentDescription(expand).fetchSemanticsNodes().size >= 3
        }
        println("SPIKE|STREAM_SETTLED=3blocks")
    }
}

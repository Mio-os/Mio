package com.mine.minechat.feature.chat.message.parts.richtext.richcontent

import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.mine.minechat.core.designsystem.theme.MineChatTheme
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * 富内容**全流程真机验收**（分家台账 T6「全流程测试」）：快照卡组合 → 协调器 settle → 引擎
 * （缓存装饰 → A 壳 WebView）→ Ready 快照面（coil-svg 解码 + 展开钮）→ **双入口之二**点击展开 →
 * 激活层（全局唯一活 WebView 直载 SVG）→ 顶栏标题 + 关闭 → 归还（层退出，快照卡仍在——列表层
 * 零依赖激活层存活 D5）。
 *
 * 宿主 = 真装配（ChatScreen 同款 locals；不经 MarkdownBlocks 路由 = 开关门控归 T8 接线后再验）。
 * 断言走字符串资源；60s = 壳加载（3.4MB JS 首解析）+ 渲染兜底（T4 实测整链 2.4s）。
 */
@RunWith(AndroidJUnit4::class)
class RichContentFullFlowTest {

    @get:Rule
    val compose = createComposeRule()

    private val res get() = InstrumentationRegistry.getInstrumentation().targetContext.resources

    @Test
    fun 快照卡就绪可展开并关闭激活层() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val host = RichContentHost(context)
        val expand = res.getString(com.mine.minechat.feature.chat.R.string.chat_rich_expand)
        val close = res.getString(com.mine.minechat.feature.chat.R.string.chat_rich_close)

        compose.setContent {
            MineChatTheme {
                CompositionLocalProvider(
                    LocalRichContentCoordinator provides host.coordinator,
                    LocalRichContentActivator provides host::requestActivation,
                ) {
                    RichContentBlockCard(
                        blockId = RichBlockId(messageId = "e2e-flow", partIndex = 0, ordinal = 0),
                        language = "mermaid",
                        code = "graph TD\nA[开始] --> B{判断}\nB -->|是| C[结束]",
                        modifier = Modifier.fillMaxWidth().padding(16.dp),
                    )
                }
                RichContentActivationLayer(host = host)
            }
        }

        // ① Ready：源码卡翻快照面，展开钮（无障碍主入口）露出
        compose.waitUntil(timeoutMillis = 60_000) {
            compose.onAllNodesWithContentDescription(expand).fetchSemanticsNodes().isNotEmpty()
        }
        // ② 双入口之二：展开钮 → 激活层（顶栏语言名 + 关闭钮）
        compose.onNodeWithContentDescription(expand).performClick()
        compose.onNodeWithText("mermaid").assertExists()
        compose.onNodeWithContentDescription(close).assertExists()
        // ③ 关闭 → 归还（层退出，快照卡仍在——列表层零依赖激活层存活，D5）
        compose.onNodeWithContentDescription(close).performClick()
        compose.waitUntil(timeoutMillis = 10_000) {
            compose.onAllNodesWithContentDescription(close).fetchSemanticsNodes().isEmpty()
        }
        assertTrue(host.activation.value == null)
        compose.onNodeWithContentDescription(expand).assertExists()
    }
}

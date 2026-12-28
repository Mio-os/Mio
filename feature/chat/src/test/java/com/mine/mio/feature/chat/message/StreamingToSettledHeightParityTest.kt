package com.mine.mio.feature.chat.message

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.onPlaced
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.unit.dp
import com.mine.mio.core.contentui.render.ContentViewport
import com.mine.mio.core.contentui.render.LocalBodyStreaming
import com.mine.mio.core.contentui.render.LocalContentViewport
import com.mine.mio.core.contentui.render.parseToArtifactCached
import com.mine.mio.core.designsystem.theme.MioTheme
import com.mine.mio.feature.chat.message.parts.richtext.MarkdownText
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import kotlin.math.abs

/**
 * 流式转定稿（LocalBodyStreaming: true -> false）排版高度一致性回归测试：
 * 覆盖标题、双层嵌套有序列表（含两位数序号 "10. "）与多段代码块，防止生成结束瞬间出现整泡高度骤缩（如 -120px 回弹）。
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], qualifiers = "w393dp-h800dp-xxhdpi")
class StreamingToSettledHeightParityTest {
    @get:Rule val compose = createComposeRule()

    @Test
    fun streamingToSettledRichMarkdownKeepsHeightWithinTwoPixels() {
        val sampleMarkdown = buildString {
            appendLine("## 架构排查结论与修改清单")
            appendLine()
            for (i in 1..12) {
                appendLine("$i. 第 $i 项长列表条目：验证流式单块列表与定稿合并段在换行边界处的严格宽度一致。")
                if (i == 3 || i == 10 || i == 11) {
                    appendLine("   - 嵌套子项 A：这条子项故意写得足够长以在 360dp 宽下发生精确自动换行并暴露 16dp 写死缩进偏差。")
                    appendLine("   - 嵌套子项 B：继续验证第二条子项在两位数序号下与流式列表完全对齐不产生额外折行。")
                }
            }
            appendLine()
            appendLine("### 核心实现代码段一")
            appendLine()
            appendLine("```kotlin")
            for (line in 1..20) {
                appendLine("val metricLine$line = computeExactHeight(step = $line, margin = 12)")
            }
            appendLine("```")
            appendLine()
            appendLine("> 引用说明：流式与定稿必须共享完全相同的代码块排版样式与列表嵌套缩进口径。")
            appendLine(">")
            appendLine("> ```kotlin")
            appendLine("> val quotedCode = checkNoItalicDrift(\"quote-code-parity\")")
            appendLine("> ```")
            appendLine()
            appendLine("1. 外层列表包裹引用与内层嵌套列表验证：")
            appendLine()
            appendLine("   > 引用块在列表内保持正确缩进且外层序号不按斜体误测宽度。")
            appendLine("   >")
            appendLine("   > - 引用内嵌套无序列表项一，拉长长度覆盖自动折行边界。")
            appendLine("   > - 引用内嵌套无序列表项二，校验竖线偏移不与正文重叠。")
            appendLine()
            appendLine("### 核心实现代码段二")
            appendLine()
            appendLine("```kotlin")
            for (line in 1..18) {
                appendLine("fun verifyParity$line(value: Int): Int = value * 2 + $line")
            }
            appendLine("```")
        }

        val artifact = parseToArtifactCached(sampleMarkdown, latex = false, cacheResult = false)
        var streaming by mutableStateOf(true)
        var measuredHeightPx = 0

        compose.setContent {
            MioTheme {
                val viewport = remember { ContentViewport() }
                CompositionLocalProvider(
                    LocalContentViewport provides viewport,
                    LocalBodyStreaming provides streaming,
                ) {
                    Box(
                        modifier = Modifier
                            .width(360.dp)
                            .verticalScroll(rememberScrollState())
                            .onPlaced { viewport.update(it) },
                    ) {
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .onSizeChanged { measuredHeightPx = it.height },
                        ) {
                            MarkdownText(
                                content = sampleMarkdown,
                                markdownEnabled = true,
                                latexEnabled = false,
                                htmlEnabled = false,
                                preparedArtifact = artifact,
                            )
                        }
                    }
                }
            }
        }

        compose.waitForIdle()
        val streamingHeightPx = measuredHeightPx
        assertTrue("Streaming height must be measured and substantial, got $streamingHeightPx", streamingHeightPx > 1000)

        compose.runOnIdle { streaming = false }
        compose.waitForIdle()
        val settledHeightPx = measuredHeightPx
        val diffPx = abs(settledHeightPx - streamingHeightPx)
        assertTrue(
            "Streaming ($streamingHeightPx px) -> Settled ($settledHeightPx px) height drift must be <= 2px, got ${settledHeightPx - streamingHeightPx}px",
            diffPx <= 2,
        )
    }
}

package com.mine.minechat.feature.chat.message.parts.richtext

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ProvideTextStyle
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.mapLatest
import com.mine.minechat.core.model.log.MineLog
import com.mine.minechat.core.model.log.ProbeGate
import com.mine.minechat.feature.chat.message.BodyBuildProbe
import com.mine.minechat.feature.chat.message.RichPerfProbe
import com.mine.minechat.feature.chat.message.parts.LocalBodyStreaming
import com.mine.minechat.feature.chat.message.parts.richtext.richcontent.LocalRichBlockOrdinals
import dev.chrisbanes.haze.HazeState
import org.jsoup.nodes.Element
import org.jsoup.nodes.Node
import org.jsoup.nodes.TextNode
import java.util.IdentityHashMap

// Markdown 正文渲染：Markdown 字符串 → 公式抽取 → JetBrains Markdown → jsoup DOM → 自绘 Compose；覆盖标题/列表/引用/代码块/公式/图片/表格。
// htmlEnabled 时额外渲染原生 HTML 标签白名单；解析在 Default 异步做、产物走 MarkdownParseCache 组合外缓存；本文件只留入口 + 块级分派。
@OptIn(ExperimentalCoroutinesApi::class)
@Composable
fun MarkdownText(
    content: String,
    modifier: Modifier = Modifier,
    color: Color = LocalContentColor.current,
    style: TextStyle = MaterialTheme.typography.bodyLarge,
    blur: Boolean = false,
    hazeState: HazeState? = null,
    markdownEnabled: Boolean = true,
    latexEnabled: Boolean = true,
    htmlEnabled: Boolean = false,
) {
    // 内容变化走 snapshotFlow 异步重解析 + 按位置重组，不整树重建（保住微光动画/图片请求的连续性）。
    ProvideTextStyle(style.copy(color = color)) {
        if (!markdownEnabled) {
            // Markdown 渲染关闭：整段退化为纯文本（不解析，公式/粗体/列表/代码块一律按原文换行显示）
            Text(
                text = content,
                style = style,
                color = color,
                softWrap = true,
                overflow = TextOverflow.Visible,
                modifier = modifier,
            )
        } else {
            // 完整渲染前置产物（Parsed + jsoup DOM）一步取自组合外缓存：冷绑定命中 = 零解析零 jsoup，
            // DOM 下游全程只读、跨 composition 共享安全（滚动卡顿治理第 1 层）
            // TODO(debug) 复现取证（结案后删）：冷组合期「命中/未命中 + 同步耗时」——命中即证明滚回零解析。
            var artifact by remember {
                val hit = MarkdownParseCache.get(content, latexEnabled) != null
                RichPerfProbe.mark(if (hit) "正文组合·解析命中" else "正文组合·解析未命中")
                mutableStateOf(RichPerfProbe.cost("正文组合·取产物", if (hit) "命中" else "未命中") {
                    parseToArtifactCached(content, latex = latexEnabled)
                })
            }
            val updatedContent by rememberUpdatedState(content)
            val updatedLatex by rememberUpdatedState(latexEnabled)
            LaunchedEffect(Unit) {
                snapshotFlow { updatedContent to updatedLatex }
                    .distinctUntilChanged()
                    .mapLatest { (text, latex) -> parseToArtifactCached(text, latex = latex) }
                    .catch { /* 解析失败回退到已渲染内容 */ }
                    .flowOn(Dispatchers.Default)
                    .collect {
                        artifact = it
                        // TODO(debug) 复现诊断（症状①开场白 HTML 不显示，结案后移除）：正文解析成什么了
                        // （pre 数/顶层节点序列/围栏语言/代码头）。⚠ 整段包闸：select("pre") 是真 CSS 查询，只在 ProbeGate.ON 时跑。
                        if (ProbeGate.ON) {
                            val firstPre = it.document.select("pre").firstOrNull()
                            val preLang = firstPre?.selectFirst("code")?.classNames()?.joinToString(",") ?: "-"
                            val preHead = firstPre?.selectFirst("code")?.wholeText()
                                ?.take(60)?.replace("\n", "\\n") ?: ""
                            MineLog.w(
                                "RichRepro",
                                "正文解析: len=${updatedContent.length} pre=${it.document.select("pre").size} " +
                                    "top=[${it.document.body().children().joinToString(",") { n -> n.tagName() }}] " +
                                    "lang=[$preLang] head=[$preHead]",
                            )
                        }
                    }
            }

            // #40 HTML 空白语义：块距全走样式（12dp ≈ 半行高），空白行字符不再供给间距；纯空白节点不产出组合件。
            Column(modifier = modifier, verticalArrangement = Arrangement.spacedBy(12.dp)) {
                // 富内容块序号（D7 第三要素：part 内文档序——pre 元素恒等键映射，重解析前缀不变 ⇒ 序号稳定）：
                // per artifact 预算一次，元素侧 [MarkdownCodeBlockElement] 经 [LocalRichBlockOrdinals] 取用
                val preOrdinals = remember(artifact) {
                    IdentityHashMap<Element, Int>().also { map ->
                        artifact.document.select("pre").forEachIndexed { i, el -> map[el] = i }
                    }
                }
                CompositionLocalProvider(
                    LocalRichBlockOrdinals provides preOrdinals,
                    // 段落记忆化的"产物世代"通道（2026-11-01）：同一 artifact 跨重组/跨 item 回收都是同一
                    // 实例 ⇒ generation 不变 ⇒ RichInlineCache 可跨组合命中；产物换代即整体失效。
                    LocalRichNodeIndex provides artifact.nodeIndex,
                ) {
                    // TODO(debug) P1 取证（**只测量不改行为**）：块分派总耗时 + 块数——与「正文构建」
                    // （MarkdownInline 的 AnnotatedString）分开量，回答「一次 16ms 的组合里，块分派占多少」。
                    val dispatchStart = System.nanoTime()
                    // 块级分段：超长单条不再一次把几千行全铺出来——首帧只铺第一页，
                    // 余下由末尾续加载行按批追加（口径见 BodyPaging；常态 ≤2 万字完全走原路径）。
                    val blocks = remember(artifact) { artifact.document.body().childNodes() }
                    val blockPrefixChars = remember(artifact) { bodyPrefixChars(blocks) }
                    // 只在本实例**首次组合**时决定是否分段：流式期禁用（尾巴在长、藏尾无收益），
                    // 且避免「流式期全铺 → 收尾瞬间塌回首屏」的可见收缩；滚出视口再回来 = 新实例 ⇒ 启用。
                    val bodyStreaming = LocalBodyStreaming.current
                    val paginationEnabled = remember {
                        !bodyStreaming && content.length > BodyPagingEnableChars
                    }
                    var pages by rememberSaveable { mutableIntStateOf(1) }
                    val visibleEnd = if (paginationEnabled) bodyVisibleEnd(blockPrefixChars, pages) else blocks.size
                    RichPerfProbe.recordCostNs(
                        "块分派 len${BodyBuildProbe.nodeBucket(visibleEnd)}",
                        System.nanoTime() - dispatchStart,
                    )
                    blocks.subList(0, visibleEnd).forEach { node ->
                        MarkdownBlock(node, artifact.parsed.formulas, blur, hazeState, htmlEnabled)
                    }
                    if (paginationEnabled && visibleEnd < blocks.size) {
                        BodyLoadMoreRow(
                            remainingBlocks = blocks.size - visibleEnd,
                            onLoad = { pages += 1 },
                        )
                    }
                }
            }
        }
    }
}

// 块级分派薄壳：文本节点直出；元素节点交 MarkdownTagBlock（单图检测 + 块级 style 继承 + 标签分派，见 MarkdownBlocks.kt）。
@Composable
internal fun MarkdownBlock(
    node: Node,
    formulas: List<String>,
    blur: Boolean,
    hazeState: HazeState?,
    htmlEnabled: Boolean = false,
) {
    when (node) {
        is TextNode -> {
            // HTML 空白语义：块级文本行 = collapseText + trim 边缘（空白节点不渲染），行内换行保真。
            val text = HtmlWhitespace.collapseText(node.wholeText).trim()
            if (text.isNotEmpty()) Text(text = text)
        }

        is Element -> MarkdownTagBlock(node, formulas, blur, hazeState, htmlEnabled)
    }
}

// 块级单图检测：元素本身是 img、或块容器内只有一张 img（允许空白文本）→ 返回其 src，否则 null。
internal fun Element.singleBlockImageSrc(): String? {
    if (tagName().lowercase() == "img") return attr("src").trim().takeIf { it.isNotEmpty() }
    val imgChildren = childNodes().filterIsInstance<Element>().filter { it.tagName().lowercase() == "img" }
    if (imgChildren.size != 1) return null
    val hasOtherContent = childNodes().any { child ->
        when (child) {
            is TextNode -> child.text().isNotBlank()
            is Element -> child.tagName().lowercase() != "img"
            else -> false
        }
    }
    if (hasOtherContent) return null
    return imgChildren.first().attr("src").trim().takeIf { it.isNotEmpty() }
}

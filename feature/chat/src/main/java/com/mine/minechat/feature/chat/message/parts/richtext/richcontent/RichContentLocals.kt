package com.mine.minechat.feature.chat.message.parts.richtext.richcontent

import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.remember
import org.jsoup.nodes.Element
import java.util.IdentityHashMap

/**
 * 富内容组合局部（方案 §3.2 挂点的穿线方式——同 [com.mine.minechat.feature.chat.message.LocalListAnchor]
 * 先例：跨层语境走 CompositionLocal，不把参数链捅穿 TextPart→MarkdownText→MarkdownBlock 五层）：
 * - [LocalRichContentCoordinator]：进程宿主（T6）在会话树根 provide；未装配 = null ⇒ 路由全走源码卡。
 * - [LocalRichContentContext]：消息侧（[ProvideRichContentContext]）per part provide——块标识两要素
 *   （messageId + partIndex）+ 双开关；快照卡据此组装 [RichBlockId]。
 * - [LocalRichBlockOrdinals]：块标识第三要素（part 内文档序）——[com.mine.minechat.feature.chat.message.parts.richtext.MarkdownText]
 *   每 artifact 落地预算一次（pre 元素 → 文档序号，IdentityHashMap 恒等键；重解析前缀不变 ⇒ 序号稳定，D7）。
 */

/** 消息侧富内容语境（块标识要素 + 双开关）。 */
internal data class RichContentContext(
    val messageId: String,
    val partIndex: Int,
    val mermaidEnabled: Boolean,
    val richHtmlEnabled: Boolean,
)

/** 渲染协调器（宿主装配；null = 未装配 ⇒ 路由照旧）。 */
internal val LocalRichContentCoordinator = compositionLocalOf<RichContentCoordinator?> { null }

/** 激活器（宿主 requestActivation；null = 未装配 ⇒ 长按/展开钮不露出激活层）。 */
internal val LocalRichContentActivator = compositionLocalOf<((RichActivationRequest) -> Unit)?> { null }

/** 消息侧语境（[ProvideRichContentContext] 提供；null = 无消息语境 ⇒ 路由照旧〔Preview/摘要等〕）。 */
internal val LocalRichContentContext = compositionLocalOf<RichContentContext?> { null }

/** pre 元素 → part 内文档序号（MarkdownText per artifact 预算；null = 未提供 ⇒ 路由照旧兜底）。 */
internal val LocalRichBlockOrdinals = compositionLocalOf<IdentityHashMap<Element, Int>?> { null }

/**
 * 正在流式生成的消息 id（会话树根 provide；null = 无流式）：**首渲成型信号**（2026-10-11）——
 * settle 去抖是「块成型」的弱代理（模型打 HTML 块间停 0.4~1.6s > 150ms 窗即泄半成品渲染，
 * 真机实证 3 秒渲 6 版），真信号 = 生成态（[com.mine.minechat.feature.chat.ChatUiState.generating]
 * + 末尾消息 id）。流式期卡片挂起首渲（源码卡/粘性面照常显示），Done 落地后一次性渲完整块。
 */
internal val LocalRichStreamingMessageId = compositionLocalOf<String?> { null }

/** 消息侧入口：per part 提供语境（块标识两要素 + 开关）。 */
@Composable
internal fun ProvideRichContentContext(
    messageId: String,
    partIndex: Int,
    mermaidEnabled: Boolean,
    richHtmlEnabled: Boolean,
    content: @Composable () -> Unit,
) {
    val context = remember(messageId, partIndex, mermaidEnabled, richHtmlEnabled) {
        RichContentContext(messageId, partIndex, mermaidEnabled, richHtmlEnabled)
    }
    CompositionLocalProvider(LocalRichContentContext provides context, content = content)
}

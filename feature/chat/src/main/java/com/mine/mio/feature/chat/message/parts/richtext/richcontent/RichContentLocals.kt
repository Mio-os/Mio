package com.mine.mio.feature.chat.message.parts.richtext.richcontent

import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.remember
import com.mine.mio.feature.chat.message.ListAnchor
import com.mine.mio.feature.chat.message.LocalListAnchor
import org.jsoup.nodes.Element
import java.util.IdentityHashMap

// 富内容组合局部：跨层语境走 CompositionLocal，不把参数链捅穿 TextPart→MarkdownText→MarkdownBlock。
// LocalRichContentCoordinator = 宿主在会话树根 provide（null ⇒ 路由全走源码卡）；
// LocalRichContentContext = 消息侧 per part provide（块标识 messageId+partIndex + Mermaid 开关）；
// LocalRichBlockOrdinals = 块标识第三要素（part 内文档序，MarkdownText per artifact 预算）。

// 消息侧富内容语境（块标识要素 + Mermaid 开关）。
internal data class RichContentContext(
    val messageId: String,
    val partIndex: Int,
    val mermaidEnabled: Boolean,
)

// 渲染协调器（宿主装配；null = 未装配 ⇒ 路由照旧）。
internal val LocalRichContentCoordinator = compositionLocalOf<RichContentCoordinator?> { null }

// 激活器（宿主 requestActivation；null = 未装配 ⇒ 长按/展开钮不露出激活层）。
internal val LocalRichContentActivator = compositionLocalOf<((RichActivationRequest, (() -> Unit)?) -> Unit)?> { null }

// 卡内捕获所属列表；全屏层在列表树外，由宿主在收层时释放这一次点击的读位。
@Composable
internal fun rememberRichContentActivator(): ((RichActivationRequest) -> Unit)? {
    val activate = LocalRichContentActivator.current ?: return null
    val anchor = LocalListAnchor.current
    return remember(activate, anchor) {
        { request -> activate(request, beginRichReading(anchor)) }
    }
}

private fun beginRichReading(anchor: ListAnchor?): (() -> Unit)? {
    if (anchor == null) return null
    val token = anchor.beginReading(detachFollow = true)
    return { anchor.endReading(token) }
}

// 消息侧语境（ProvideRichContentContext 提供；null = 无消息语境 ⇒ 路由照旧〔Preview/摘要等〕）。
internal val LocalRichContentContext = compositionLocalOf<RichContentContext?> { null }

// pre 元素 → part 内文档序号（MarkdownText per artifact 预算；null = 未提供 ⇒ 路由照旧兜底）。
internal val LocalRichBlockOrdinals = compositionLocalOf<IdentityHashMap<Element, Int>?> { null }

// 正在流式生成的消息 id（会话树根 provide；null = 无流式）：首渲成型信号——
// 流式期卡片挂起首渲（源码卡/粘性面照常显示），Done 落地后一次性渲完整块。
internal val LocalRichStreamingMessageId = compositionLocalOf<String?> { null }

// 消息侧入口：per part 提供语境（块标识两要素 + 开关）。
@Composable
internal fun ProvideRichContentContext(
    messageId: String,
    partIndex: Int,
    mermaidEnabled: Boolean,
    content: @Composable () -> Unit,
) {
    val context = remember(messageId, partIndex, mermaidEnabled) {
        RichContentContext(messageId, partIndex, mermaidEnabled)
    }
    CompositionLocalProvider(LocalRichContentContext provides context, content = content)
}

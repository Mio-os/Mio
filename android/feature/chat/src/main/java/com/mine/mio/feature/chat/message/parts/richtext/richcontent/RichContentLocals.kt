package com.mine.mio.feature.chat.message.parts.richtext.richcontent

import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.remember
import com.mine.mio.feature.chat.message.LocalListAnchor

// 消息侧富内容语境（Mermaid 开关）。
internal data class RichContentContext(
    val mermaidEnabled: Boolean,
)

// 激活器（宿主 requestActivation；null = 未装配 ⇒ 展开钮不露出激活层）。
internal val LocalRichContentActivator = compositionLocalOf<((RichActivationRequest) -> Unit)?> { null }

// 卡内捕获所属列表；全屏层在列表树外，这一次点击发出真实阅读意图。
@Composable
internal fun rememberRichContentActivator(): ((RichActivationRequest) -> Unit)? {
    val activate = LocalRichContentActivator.current ?: return null
    val anchor = LocalListAnchor.current
    return remember(activate, anchor) {
        { request ->
            anchor?.enterReading()
            activate(request)
        }
    }
}

// 消息侧语境（ProvideRichContentContext 提供；null = 无消息语境〔Preview/摘要等〕）。
internal val LocalRichContentContext = compositionLocalOf<RichContentContext?> { null }

// 消息侧入口：per part 提供 Mermaid 开关语境。
@Composable
internal fun ProvideRichContentContext(
    @Suppress("UNUSED_PARAMETER") messageId: String,
    @Suppress("UNUSED_PARAMETER") partIndex: Int,
    mermaidEnabled: Boolean,
    content: @Composable () -> Unit,
) {
    val context = remember(mermaidEnabled) { RichContentContext(mermaidEnabled) }
    CompositionLocalProvider(LocalRichContentContext provides context, content = content)
}

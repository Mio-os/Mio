package com.mine.mio.feature.chat.message.parts.richtext.richcontent

// 富内容全屏 WebView 激活契约：仅承载 HTML 原文与 Mermaid 源码全屏激活。

internal sealed interface RichActivationRequest {
    data class MermaidSource(val source: String) : RichActivationRequest
    data class Html(val source: String) : RichActivationRequest
}

// 激活层会话（唯一在席，新请求顶旧会话）：HTML 原文或 Mermaid 源码二选一；gen = 代次令牌。
internal data class RichActivation(
    val title: String,
    val html: String?,
    val gen: Long = 0L,
    val mermaidSource: String? = null,
)

// 激活层活页就绪态：就绪以本次代次 postVisualStateCallback 为准；失败/超时给明确错误面 + 重试出口。
internal sealed interface RichActivationLiveState {
    data object Masked : RichActivationLiveState
    data object Live : RichActivationLiveState
    data class Failed(val reason: String) : RichActivationLiveState
}

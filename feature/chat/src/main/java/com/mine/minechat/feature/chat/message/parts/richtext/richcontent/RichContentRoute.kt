package com.mine.minechat.feature.chat.message.parts.richtext.richcontent

// 代码块富内容路由判定（纯函数 JVM 可测）：html/htm → WebView 直载；mermaid → 离线壳；其余照旧源码卡。
// 前置门 = 设置开关（mermaid 偏好 / 代码块 HTML 富渲染偏好），关 = 照旧源码卡。
internal object RichContentRoute {

    // 语言归一：html/htm → "html"；mermaid → "mermaid"；其余 → null = 不路由。
    fun normalize(language: String): String? = when (language.trim().lowercase()) {
        "html", "htm" -> "html"
        "mermaid" -> "mermaid"
        else -> null
    }

    // 路由判定：normalize 不认 / 对应门关 → PlainCode（历史行为）。
    fun decide(language: String, mermaidEnabled: Boolean, richHtmlEnabled: Boolean): RichRoute {
        val normalized = normalize(language) ?: return RichRoute.PlainCode
        return when (normalized) {
            "mermaid" -> if (mermaidEnabled) RichRoute.Rich("mermaid") else RichRoute.PlainCode
            "html" -> if (richHtmlEnabled) RichRoute.Rich("html") else RichRoute.PlainCode
            else -> RichRoute.PlainCode
        }
    }
}

// 路由结论：Rich 走富内容管线（language 已归一）；PlainCode 照旧 MarkdownCodeBlock。
internal sealed interface RichRoute {
    data object PlainCode : RichRoute
    data class Rich(val language: String) : RichRoute
}

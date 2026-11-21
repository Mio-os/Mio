package com.mine.minechat.feature.chat.message.parts.richtext.richcontent

// HTML 与普通代码走源码卡，只有开启的 Mermaid 进入快照管线。
internal object RichContentRoute {

    // 语言归一：html/htm → "html"；mermaid → "mermaid"；其余 → null = 不路由。
    fun normalize(language: String): String? = when (language.trim().lowercase()) {
        "html", "htm" -> "html"
        "mermaid" -> "mermaid"
        else -> null
    }

    // 路由判定：normalize 不认 / 对应门关 → PlainCode（历史行为）。
    fun decide(language: String, mermaidEnabled: Boolean): RichRoute {
        val normalized = normalize(language) ?: return RichRoute.PlainCode
        return when (normalized) {
            "mermaid" -> if (mermaidEnabled) RichRoute.Rich("mermaid") else RichRoute.PlainCode
            "html" -> RichRoute.HtmlSource
            else -> RichRoute.PlainCode
        }
    }
}

// 路由结论：Rich 走富内容管线（language 已归一）；PlainCode 照旧 MarkdownCodeBlock。
internal sealed interface RichRoute {
    data object PlainCode : RichRoute
    data object HtmlSource : RichRoute
    data class Rich(val language: String) : RichRoute
}

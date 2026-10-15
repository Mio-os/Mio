package com.mine.minechat.feature.chat.message.parts.richtext.richcontent

/**
 * 代码块富内容**路由判定**（方案 §3.2，纯函数 JVM 可测）：
 * `html/htm` → B 类（③ WebView 直载）；`mermaid` → A 类（③ 离线壳）；**其余语言照旧源码卡**（零改动）。
 * 前置门 = 设置开关（D20：A 门 = mermaid 偏好、B 门 = 代码块 HTML 富渲染偏好〔≠ htmlEnabled 正文白名单，
 * 坑点 #15〕）——关 = 照旧源码卡。协调器可用性由调用侧判（宿主未装配 = 全部照旧）。
 * 2026-10-15 起废除 B 类净/脏活性分派（② 原生净档全族删除）：html 一律 ③ 直载——
 * 保真度（真 Chromium 渲染）换性能（快照两段式 + 位图内存），用户明令。
 * ToolStep 复用 [MarkdownCodeBlock] 不经本路由（待裁 #7 维持不路由缺省）。
 */
internal object RichContentRoute {

    /** 语言归一：html/htm → "html"；mermaid → "mermaid"；其余（含 plaintext/空）→ null = 不路由。 */
    fun normalize(language: String): String? = when (language.trim().lowercase()) {
        "html", "htm" -> "html"
        "mermaid" -> "mermaid"
        else -> null
    }

    /** 路由判定：[normalize] 不认 / 对应门关 → [RichRoute.PlainCode]（历史行为）。 */
    fun decide(language: String, mermaidEnabled: Boolean, richHtmlEnabled: Boolean): RichRoute {
        val normalized = normalize(language) ?: return RichRoute.PlainCode
        return when (normalized) {
            "mermaid" -> if (mermaidEnabled) RichRoute.Rich("mermaid") else RichRoute.PlainCode
            "html" -> if (richHtmlEnabled) RichRoute.Rich("html") else RichRoute.PlainCode
            else -> RichRoute.PlainCode
        }
    }
}

/** 路由结论：[Rich] 走富内容管线（language 已归一）；[PlainCode] 照旧 [MarkdownCodeBlock]。 */
internal sealed interface RichRoute {
    data object PlainCode : RichRoute
    data class Rich(val language: String) : RichRoute
}

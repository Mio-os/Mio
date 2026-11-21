package com.mine.minechat.feature.chat.message.parts.richtext.richcontent

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

// A 壳数据通道协议（WebMessageListener 双向 JSON）：宿主 → 壳 render 请求；壳 → 宿主 shell-ready/rendered/error 回执。
// 图源永不进字符串拼接（数据通道从机制上杜绝注入面）；reqId = 回执配对键，迟到回执按未知 reqId 丢弃。
// 壳侧实现 = assets/richcontent/mermaid-shell.html；codec 纯 JVM 可测。
internal object RichShellProtocol {

    private val json = Json {
        ignoreUnknownKeys = true // 壳与宿主不同步升级时未知字段不炸（可再生资产 + 同 APK 发行 ⇒ 低风险）
        encodeDefaults = false
        explicitNulls = false
    }

    fun encodeRequest(reqId: String, source: String, theme: String, themeVariables: Map<String, String>): String =
        json.encodeToString(
            ShellMessage.serializer(),
            ShellMessage(kind = "render", reqId = reqId, source = source, theme = theme, themeVariables = themeVariables),
        )

    // 宿主侧解壳回执；坏 JSON / 结构不符 → null（调用方丢弃，绝不炸渲染链）。
    fun decodeReply(text: String): ShellMessage? = runCatching {
        json.decodeFromString(ShellMessage.serializer(), text)
    }.getOrNull()

    @Serializable
    internal data class ShellMessage(
        val kind: String? = null,
        val reqId: String? = null,
        val source: String? = null,
        val theme: String? = null,
        val themeVariables: Map<String, String>? = null,
        val svg: String? = null,
        val width: Int? = null,
        val height: Int? = null,
        val error: String? = null,
    )
}

package com.mine.minechat.feature.chat.message.parts.richtext.richcontent

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/**
 * A 壳**数据通道协议**（方案 §3.4 / D9，WebMessageListener 双向 JSON）：
 * - 宿主 → 壳：`{kind:"render", reqId, source, theme, themeVariables}`（经 WebViewCompat.postWebMessage
 *   → 壳 window message 事件）；
 * - 壳 → 宿主：`{kind:"shell-ready"}`（壳加载即报，D11 预热）｜`{kind:"rendered", reqId, svg, width, height}`｜
 *   `{kind:"error", reqId, error}`（经注入对象 minechat.postMessage → 宿主 onPostMessage）。
 * 图源**永不进字符串拼接**（postMessage 数据通道从机制上杜绝注入面）；reqId = 回执配对键——
 * 作废/超时后迟到的回执按未知 reqId 丢弃（协调器代次护栏之外的引擎侧第二道闸）。
 * 壳侧实现 = assets/richcontent/mermaid-shell.html（自写可信页）；codec 纯 JVM 可测。
 */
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

    /** 宿主侧解壳回执；坏 JSON / 结构不符 → null（调用方丢弃，绝不炸渲染链）。 */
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

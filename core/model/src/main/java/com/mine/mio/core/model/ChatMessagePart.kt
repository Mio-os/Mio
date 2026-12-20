package com.mine.mio.core.model

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonElement

// 工具调用全生命周期显式状态（与 Rust `mio_model::ToolCallStatus` 1:1 对齐，严禁把中断洗白成空白成功）。
@Serializable
enum class ToolCallStatus {
    @SerialName("STREAMING_ARGS") STREAMING_ARGS,
    @SerialName("AWAITING_APPROVAL") AWAITING_APPROVAL,
    @SerialName("RUNNING") RUNNING,
    @SerialName("BACKGROUNDED") BACKGROUNDED,
    @SerialName("SUCCEEDED") SUCCEEDED,
    @SerialName("FAILED") FAILED,
    @SerialName("TIMED_OUT") TIMED_OUT,
    @SerialName("CANCELLED") CANCELLED,
    @SerialName("DENIED") DENIED,
    @SerialName("INTERRUPTED") INTERRUPTED;

    val isActive: Boolean
        get() = this == STREAMING_ARGS || this == AWAITING_APPROVAL || this == RUNNING || this == BACKGROUNDED

    val isForegroundActive: Boolean
        get() = this == STREAMING_ARGS || this == AWAITING_APPROVAL || this == RUNNING

    val isErrorLike: Boolean
        get() = this == FAILED || this == TIMED_OUT || this == DENIED

    val isInterruptedLike: Boolean
        get() = this == CANCELLED || this == INTERRUPTED
}

// 消息内容块（多段式）：一条消息由多个 part 按序组成，每个 part 对应一种「渲染容器」
@Serializable
sealed interface ChatMessagePart {

    // 思考内容块：渲染为可折叠的「思考容器」；finishedAt == null 表示仍在思考。
    // signature = Claude 加密签名（历史 thinking 块必须带原始签名回传），其它协议恒 null
    @Serializable
    @SerialName("thinking")
    data class Thinking(
        val content: String,
        val createdAt: Long = 0L,
        val finishedAt: Long? = null,
        val signature: String? = null,
    ) : ChatMessagePart

    // 正文纯文本块：直接打印，暂不解析 Markdown
    @Serializable
    @SerialName("text")
    data class Text(val content: String) : ChatMessagePart

    // 工具调用/结果块：渲染为「工具容器」；running == true 表示仍处于活跃态（含参数流式生成/审批/执行/后台托管）。
    // status = 显式 10 态生命周期（null 兼容旧行，由 effectiveStatus() 推导）；
    // jobId = 后台托管作业 ID（Shell process_id / 视频或 ComfyUI task_id），终态后用于原地回填；
    // toolCallId = 服务商原样调用 id（tool_use ↔ tool_result 配对键），null = 老行/未回报；
    // thoughtSignature = Gemini 等协议工具调用的加密思考签名（复用 message_part.signature 列持久化）。
    @Serializable
    @SerialName("tool")
    data class Tool(
        val name: String,
        val content: String = "",
        val arguments: String = "",
        val running: Boolean = false,
        val status: ToolCallStatus? = null,
        val jobId: String? = null,
        val toolCallId: String? = null,
        val thoughtSignature: String? = null,
    ) : ChatMessagePart {
        fun effectiveStatus(): ToolCallStatus = status ?: if (running) {
            ToolCallStatus.RUNNING
        } else {
            ToolCallStatus.SUCCEEDED
        }
    }

    // 图片附件：file:// 地址（base64 压缩与编码在 network 层进行）
    @Serializable
    @SerialName("image")
    data class Image(val url: String) : ChatMessagePart

    // 文件附件：file:// 地址 + 显示文件名（内容在提示词管线按 text 转成文本）
    @Serializable
    @SerialName("document")
    data class Document(val url: String, val fileName: String) : ChatMessagePart

    // 上下文压缩摘要块：一条真树消息行（role 恒 Assistant）里唯一的 part，语义 = 该段历史已折叠成 content。
    // 摘要是树上一等节点（分叉/切版本零特殊处理）；「折叠」体现在读取窗口（prompt 组装与分页从最新摘要起算），老行不删。
    // foldedFromId/foldedToId = 被折叠区间的首/末消息 id（供「展开」还原与「已折叠 N 条」显示）
    @Serializable
    @SerialName("summary")
    data class Summary(
        val content: String,
        val foldedFromId: String,
        val foldedToId: String,
        val createdAt: Long = 0L,
    ) : ChatMessagePart

    // 交付物块（#72 M4）：present 工具宣告的成品文件——path = file:// 绝对路径；description = 一句话说明。
    // 渲染为交付卡（打开按钮走系统查看器）；不进任何 prompt 通道（与 Image 展示通道同律）。
    @Serializable
    @SerialName("deliverable")
    data class Deliverable(val path: String, val description: String) : ChatMessagePart

    @Serializable
    @SerialName("web_search")
    data class WebSearch(val report: NativeSearchReport) : ChatMessagePart

    // A2UI 卡片块：raw = 哨兵标签全文（含 <a2ui-json>/</a2ui-json>）——单一真相，
    // 信封派生（渲染）与历史回传（prompt）都从 raw 取；closed 由尾标签推导不落库（方案档案 D2）。
    // 流式中途被截（闭标签未到）⇒ closed=false 终态 ⇒ 渲染面降级源码块（半截落库语义）。
    @Serializable
    @SerialName("a2ui")
    data class A2ui(val raw: String) : ChatMessagePart {
        val closed: Boolean get() = raw.endsWith(A2uiProtocol.CLOSE_TAG)
    }

    // MCP Apps 交互视图块（#120 M3）：由声明 _meta.ui.resourceUri 的 MCP 工具结果附加；
    // 聊天内渲染为固定高度入口卡、点击进全屏沙箱容器，不进任何 prompt 通道。
    @Serializable
    @SerialName("mcp_app")
    data class McpApp(
        val serverId: String,
        val toolName: String,
        val resourceUri: String,
        val title: String = "",
        val arguments: String = "",
        val resultJson: String = "",
    ) : ChatMessagePart

    // 钩子/回合自动化执行过程块（对齐 Claude Agent SDK hook_started/response 与 DSH turn-process）：
    // 与 Thinking/Tool 同构归入大回复气泡的过程折叠段；running == true 表示仍在执行，
    // 完成后原位定格为可展开的执行日志（触发阶段、结果状态、耗时与摘要）；不进 prompt 历史。
    @Serializable
    @SerialName("hook")
    data class Hook(
        val hookId: String,
        val stage: String,
        val title: String,
        val detail: String = "",
        val status: String = "completed",
        val durationMs: Long? = null,
        val running: Boolean = false,
    ) : ChatMessagePart

    // 跨轮协议原生状态块（不向 UI/FTS/复制/导出/压缩暴露）：
    // 以 untagged JSON 存入 message_part.content（零加列，超 131KB 自动走 MessagePartBlobStore），
    // 按 (protocol, originProviderId, originModelId) 精确来源门控回放。
    @Serializable
    @SerialName("native_state")
    data class NativeState(
        val protocol: String,
        val originProviderId: String = "",
        val originModelId: String = "",
        val payload: JsonElement,
        val blockOrder: List<String>? = null,
    ) : ChatMessagePart
}

// 规范化提供商来源指纹（长度前缀防 providerId 含 `@`/`:` 碰撞，与 Rust `canonical_provider_origin` 逐字节一致）。
fun canonicalProviderOrigin(providerId: String, baseUrl: String): String {
    val id = providerId.trim()
    val normUrl = baseUrl.trim().trimEnd('/').lowercase()
    return "${id.length}:$id@$normUrl"
}

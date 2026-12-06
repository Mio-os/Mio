package com.mine.mio.core.model

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonObject

// 工具来源：本地（进程内实现）、MCP（转发远程 MCP server）或插件（跨进程 V8 沙箱执行 JS）
enum class ToolSource { LOCAL, MCP, PLUGIN }

// 审批策略：工具声明所属档位，由分发管道统一执行；ALLOW=放行，ASK=须过审批闸，DENY=一律拒绝
enum class ToolApprovalPolicy { ALLOW, ASK, DENY }

// 工具并发执行模式：AUTO 按 access == ToolAccess.READ 判并行（fail-closed）；PARALLEL 显式允许并行；EXCLUSIVE 必须独占串行。
enum class ToolExecutionMode { AUTO, PARALLEL, EXCLUSIVE }

// MCP Apps 工具 UI 元数据（_meta.ui）：resourceUri 指向 ui:// HTML 资源；visibility 控制对模型/应用可见性。
@Serializable
data class McpAppUiMeta(
    val resourceUri: String = "",
    val visibility: Set<String> = emptySet(),
    val title: String = "",
) {
    val hasUiResource: Boolean get() = resourceUri.isNotBlank()
    val visibleToModel: Boolean get() = visibility.isEmpty() || "model" in visibility
    val visibleToApp: Boolean get() = visibility.isEmpty() || "app" in visibility
}

// 工具声明：给 LLM 看的 name / description / JSON Schema；本地与 MCP 统一成这一份
data class ToolDefinition(
    val name: String,
    val description: String,
    // 参数 JSON Schema（JsonObject 承载，透传给各 provider）
    val inputSchema: JsonObject,
    val source: ToolSource,
    // 工具分组 id（本地工具填组名，MCP 工具填 server id）；用于把 localTools 组 id 解析成工具清单
    val group: String = "",
    // 审批策略（默认放行；危险工具声明 ASK，由分发管道统一拦截）
    val approval: ToolApprovalPolicy = ToolApprovalPolicy.ALLOW,
    val access: ToolAccess = ToolAccess.UNKNOWN,
    val executionMode: ToolExecutionMode = ToolExecutionMode.AUTO,
    // 外层协作超时（ms）：null 用分发器默认值（120s），0 表示由工具自身或交互等待管控（豁免外层短超时）。
    val timeoutMs: Long? = null,
    val mcpUi: McpAppUiMeta? = null,
    // 需要交互宿主才能暴露与执行（如 ask_user_question），取代权限层按工具名字符串硬特判。
    val requiresInteractionHost: Boolean = false,
    // 不进入默认模型工具目录暴露（仅由特定内部管线按需注入，如 memory_scene）。
    val hiddenFromModelCatalog: Boolean = false,
) {
    fun effectiveExecutionMode(): ToolExecutionMode = when (executionMode) {
        ToolExecutionMode.AUTO -> if (access == ToolAccess.READ) ToolExecutionMode.PARALLEL else ToolExecutionMode.EXCLUSIVE
        ToolExecutionMode.PARALLEL -> ToolExecutionMode.PARALLEL
        ToolExecutionMode.EXCLUSIVE -> ToolExecutionMode.EXCLUSIVE
    }
}

// 当前轮生效模型的多模态输入能力快照：工具执行期据此判断是否可将图片/视频/音频直接传给模型，
// 未开启对应能力时在工具层优雅报错，避免后续请求因不支持媒体而 400 中断。
data class ModelMediaCapabilities(
    val supportsImageInput: Boolean = true,
    val supportsVideoInput: Boolean = false,
    val supportsAudioInput: Boolean = false,
    val modelDisplayName: String = "",
)

// 工具执行结果：回传模型的文本 + 是否出错 + 回显用户的图片（file:// URI，仅展示通道，不回传模型）。
data class ToolResultContent(
    val text: String,
    val isError: Boolean = false,
    val images: List<String> = emptyList(),
    // 模型可见图片（file:// 本地路径或图库引用；视觉通道）：回填协议转成紧随的 user 图片消息进下一步请求，三协议通吃
    val modelImages: List<String> = emptyList(),
    // 模型可见视频（本地 MP4 等；视频输入通道）：回填协议转成紧随的 user 视频消息进下一步请求
    val modelVideos: List<PromptVideo> = emptyList(),
    // 交付卡通道（#72 M4）：present 宣告的成品文件，回填时追加为 Deliverable part（展示+落库，不进 prompt）
    val deliverables: List<ChatMessagePart.Deliverable> = emptyList(),
    // MCP Apps 交互视图通道（#120 M3）：展示+落库，不进 prompt
    val mcpApp: ChatMessagePart.McpApp? = null,
    // 已派出的必需子执行对应的收件箱回执 ID，只供本轮完成条件消费。
    val requiredReceiptId: String? = null,
    // 视频等工具成品的有类型交付；图片仍沿 images 保持聊天回显。
    val artifacts: List<RunOutputArtifact> = emptyList(),
    // 工具钩子附加的模型可见提醒：回填时作为批次后的独立提醒消息进入模型上下文，不污染工具原始文本或 UI 卡片。
    val additionalContexts: List<String> = emptyList(),
)

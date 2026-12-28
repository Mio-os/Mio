package com.mine.mio.feature.chat.message

import androidx.compose.runtime.Immutable
import androidx.compose.runtime.compositionLocalOf
import com.mine.mio.core.model.AssistantHeaderDisplay
import com.mine.mio.core.model.ModelInfo
import dev.chrisbanes.haze.HazeState

// 当前渲染正文所属消息与 part 下标（供摘要展开键与工具结果归属读取）。
internal data class ReadPart(val message: String, val part: Int)
internal val LocalReadPart = compositionLocalOf<ReadPart?> { null }

// 消息头「按条取模型」的查表件：键 = message.modelId（库主键）。
// ⚠ 故意不重写 equals（判等 = 同一实例）：本件随模型表整体重建，若走 Map 深比较，
// 流式每帧都会把全部可见条目拖进一次 O(n) 数据类比对；引用判等让「模型表没换」恒定短路。
@Immutable
class MessageModelIndex(private val byId: Map<String, ModelInfo>) {
    operator fun get(modelId: String?): ModelInfo? = modelId?.let(byId::get)

    companion object {
        val Empty = MessageModelIndex(emptyMap())
    }
}

// 由模型全量清单建索引（调用方自行 remember(models) 缓存）。
fun messageModelIndex(models: List<ModelInfo>): MessageModelIndex =
    MessageModelIndex(models.associateBy { it.id })

// 消息列表渲染配置：把 ChatScreen 收集到的渲染/展示开关与身份信息打包一处透传。
// 毛玻璃偏好不在本包——表面引擎 LocalSurfaceEngine 页面级提供，消息树组件读引擎。
data class MessageDisplayConfig(
    // 渲染
    val hazeState: HazeState? = null,
    val markdownEnabled: Boolean = true,
    val latexEnabled: Boolean = true,
    val htmlEnabled: Boolean = false,
    // A 类 mermaid 富渲染门（≠ 正文管线）
    val mermaidEnabled: Boolean = false,
    // B 类代码块 HTML 富渲染门（≠ htmlEnabled 正文白名单）
    // 展示开关
    // 消息生成头像涌动：生成中末尾流式助手头像轮廓花边旋转（默认开）
    val avatarSurge: Boolean = true,
    val userAvatar: Boolean = false,
    // 显示消息气泡（用户 + 助手正文气泡同开同关）
    val messageBubble: Boolean = true,
    // 用户原始消息气泡偏好（不受 StylePack.suspensions.suspendMessageBubble 投影抹除，供自绘硬框舞台保留内嵌内容表面）
    val userMessageBubblePreference: Boolean = messageBubble,
    val assistantHeader: AssistantHeaderDisplay = AssistantHeaderDisplay.Assistant,
    val dateTime: Boolean = true,
    val tokenStats: Boolean = true,
    // 行为开关（2x2 滚动行为矩阵：自动滚动 × 发送后用户消息置顶）
    val autoScroll: Boolean = true,
    val pinUserMessage: Boolean = false,
    // 身份（用户 / 助手 / 当前模型）
    val userName: String = "Mine",
    val userAvatarImage: String = "",
    val assistantName: String = "",
    val assistantAvatarImage: String = "",
    // 当前模型显示名（显示宏 {{model}} 上下文用；不是消息头的真相源，见 modelsById）
    val modelName: String = "",
    // 当前模型 wire 名（无 modelId 的历史病行回落时做图标匹配）
    val modelWireName: String = "",
    // 每条消息自己那轮用的模型（键 = message.modelId 库主键）：切模型只换「接下来」的图标，
    // 历史气泡恒按当时模型显示；查不到 = 旧数据/用户行 ⇒ 回落当前模型。
    val modelIndex: MessageModelIndex = MessageModelIndex.Empty,
)
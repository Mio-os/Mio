package com.mine.minechat.feature.chat.message

import com.mine.minechat.core.model.AssistantHeaderDisplay
import dev.chrisbanes.haze.HazeState

// 消息列表渲染配置：把 ChatScreen 收集到的渲染/展示开关与身份信息打包一处透传。
data class MessageDisplayConfig(
    // 渲染
    // 毛玻璃效果（全局一闸）：消息侧全部玻璃同开同关
    val glassBlur: Boolean = false,
    val hazeState: HazeState? = null,
    val markdownEnabled: Boolean = true,
    val latexEnabled: Boolean = true,
    // 原生 HTML 白名单渲染（关闭时未知标签剥壳只留纯文本；≠ richHtml）
    val htmlEnabled: Boolean = false,
    // A 类 mermaid 富渲染门（≠ 正文管线）
    val mermaidEnabled: Boolean = false,
    // B 类代码块 HTML 富渲染门（≠ htmlEnabled 正文白名单）
    val richHtmlEnabled: Boolean = false,
    // 展示开关
    // 消息生成头像涌动：生成中末尾流式助手头像轮廓花边旋转（默认开）
    val avatarSurge: Boolean = true,
    val userAvatar: Boolean = false,
    // 显示消息气泡（用户 + 助手正文气泡同开同关）
    val messageBubble: Boolean = true,
    val assistantHeader: AssistantHeaderDisplay = AssistantHeaderDisplay.Assistant,
    val dateTime: Boolean = true,
    val tokenStats: Boolean = true,
    val autoCollapseThinking: Boolean = true,
    // 身份（用户 / 助手 / 当前模型）
    val userName: String = "Mine",
    val userAvatarImage: String = "",
    val assistantName: String = "",
    val assistantAvatarImage: String = "",
    val modelName: String = "",
)
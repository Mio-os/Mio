package com.mine.minechat.feature.chat.message

import com.mine.minechat.core.model.AssistantHeaderDisplay
import dev.chrisbanes.haze.HazeState

/**
 * 消息列表渲染配置：把 ChatScreen 收集到的渲染 / 展示开关与身份信息打包一处透传，
 * 替代原先逐项布尔的 blur / hazeState / markdownEnabled / latexEnabled 长参数链。
 * 单条消息头部（头像 + 名称 + 时间）、气泡（显隐 × 毛玻璃）、Token 统计、思考折叠均从此读取。
 */
data class MessageDisplayConfig(
    // 渲染
    /** 毛玻璃效果（全局一闸，设置·视觉·特效）：消息侧全部玻璃（气泡/摘要卡/思考块/代码块等）同开同关 */
    val glassBlur: Boolean = false,
    val hazeState: HazeState? = null,
    val markdownEnabled: Boolean = true,
    val latexEnabled: Boolean = true,
    /** 原生 HTML 白名单渲染（偏好·渲染·正文 HTML；关闭时未知标签剥壳只留纯文本 = 历史行为；≠ [richHtml]，坑点 #15） */
    val htmlEnabled: Boolean = false,
    /** A 类 mermaid 富渲染门（偏好·渲染·图表；≠ 正文管线。T8 已接线 = preference.mermaid；出厂关 = 待裁 #6 裁定） */
    val mermaidEnabled: Boolean = false,
    /** B 类代码块 HTML 富渲染门（偏好·渲染·代码块 HTML 渲染；≠ [htmlEnabled] 正文白名单，坑点 #15。T8 已接线 = preference.richHtml；出厂关 = 待裁 #6 裁定） */
    val richHtmlEnabled: Boolean = false,
    // 展示开关
    /** 消息生成头像涌动：生成中末尾流式助手头像轮廓花边旋转（设置·视觉·特效，默认开） */
    val avatarSurge: Boolean = true,
    val userAvatar: Boolean = false,
    /** 显示消息气泡（用户 + 助手正文气泡同开同关；原双开关归一） */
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
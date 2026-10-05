package com.mine.minechat.core.model

/**
 * 偏好相关开关的聚合：渲染 / 交互 / 展示 / 功能 四组。
 * 与 [ThemeSettings]、[EffectSettings] 并列，均经 SettingsRepository 落盘到 Preferences DataStore。
 * 已接入：markdown / latex / html（渲染组）由 chat 渲染层消费（html = 原生 HTML 标签白名单渲染）；
 * 展示组（userAvatar / messageBubble / assistantHeader /
 * dateTime / tokenStats / foldThinking）由 chat 消息头部 / 气泡 / 统计行 / 思考折叠消费；
 * restoreLastSession（交互组，2026-09-21）由 app 启动恢复链消费（BootstrapService：开 = 回到退出前
 * 会话，关 = 懒播种新聊天态，两态都不建空会话）；
 * 其余各项（mermaid / autoScroll / haptic / navButton / httpBody）仍仅「落盘、未接入」。
 */
data class PreferenceSettings(
    // 渲染
    val markdown: Boolean = true,
    val latex: Boolean = true,
    val mermaid: Boolean = false,
    val html: Boolean = false,
    // 交互
    val autoScroll: Boolean = true,
    val haptic: Boolean = false,
    val navButton: Boolean = false,
    val restoreLastSession: Boolean = true,
    // 展示
    val userAvatar: Boolean = false,
    /** 显示消息气泡（用户 + 助手正文气泡同开同关；原 userBubble/assistantBubble 双开关归一，旧 DataStore key 已弃用不读） */
    val messageBubble: Boolean = true,
    val assistantHeader: AssistantHeaderDisplay = AssistantHeaderDisplay.Assistant,
    val dateTime: Boolean = true,
    val tokenStats: Boolean = true,
    val foldThinking: Boolean = true,
    // 功能
    val httpBody: Boolean = false,
)
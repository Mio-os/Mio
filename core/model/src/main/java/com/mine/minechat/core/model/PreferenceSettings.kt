package com.mine.minechat.core.model

// 偏好开关聚合（渲染/交互/展示/功能四组），供设置页读写、DataStore 持久化，各消费方按组接入
data class PreferenceSettings(
    // 渲染
    val markdown: Boolean = true,
    val latex: Boolean = true,
    // A 类 mermaid 图表富渲染门；关 = 照旧源码卡
    val mermaid: Boolean = false,
    // 正文原生 HTML 标签白名单（≠ 代码块 B 类 richHtml）
    val html: Boolean = false,
    // B 类代码块 HTML 富渲染门；关 = 照旧源码卡
    val richHtml: Boolean = false,
    // 交互
    val autoScroll: Boolean = true,
    val haptic: Boolean = false,
    val navButton: Boolean = false,
    val restoreLastSession: Boolean = true,
    // 展示
    val userAvatar: Boolean = false,
    // 显示消息气泡（用户 + 助手正文气泡同开同关）
    val messageBubble: Boolean = true,
    val assistantHeader: AssistantHeaderDisplay = AssistantHeaderDisplay.Assistant,
    val dateTime: Boolean = true,
    val tokenStats: Boolean = true,
    val foldThinking: Boolean = true,
    // 功能
    val httpBody: Boolean = false,
)

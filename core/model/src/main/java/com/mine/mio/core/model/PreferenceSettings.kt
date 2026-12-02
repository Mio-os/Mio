package com.mine.mio.core.model

// 偏好开关聚合（渲染/交互/展示/功能四组），供设置页读写、DataStore 持久化，各消费方按组接入
data class PreferenceSettings(
    // 渲染
    val markdown: Boolean = true,
    val latex: Boolean = true,
    // A 类 mermaid 图表富渲染门；关 = 照旧源码卡
    val mermaid: Boolean = false,
    val html: Boolean = false,
    // B 类代码块 HTML 富渲染门；关 = 照旧源码卡
    // 交互
    val autoScroll: Boolean = true,
    // 发送后将用户消息置顶显示（默认关；与 autoScroll 组成 2×2 滚动行为矩阵）
    val pinUserMessage: Boolean = false,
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
    // 功能
    val httpBody: Boolean = false,
    // 后台实时进度与审批流体云通知（Android 16 Live Updates，低版本自动降级为实时通知）
    val liveUpdateNotification: Boolean = true,
)

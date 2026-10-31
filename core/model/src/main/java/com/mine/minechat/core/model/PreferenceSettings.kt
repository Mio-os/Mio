package com.mine.minechat.core.model

/**
 * 偏好相关开关的聚合：渲染 / 交互 / 展示 / 功能 四组。
 * 与 [ThemeSettings]、[EffectSettings] 并列，均经 SettingsRepository 落盘到 Preferences DataStore。
 * 已接入：markdown / latex / html（渲染组）由 chat 渲染层消费（html = 原生 HTML 标签白名单渲染，
 * **≠ [richHtml]**——后者管代码块 B 类富渲染，坑点 #15 两门各管各的）；
 * mermaid / richHtml（渲染组，富内容渲染 T8 接线：A 类图表门 / B 类代码块 HTML 门，出厂双关 =
 * 待裁 #6 裁定「默认保守」）由 chat 消息侧富内容路由消费；
 * 展示组（userAvatar / messageBubble / assistantHeader /
 * dateTime / tokenStats / foldThinking）由 chat 消息头部 / 气泡 / 统计行 / 思考折叠消费；
 * restoreLastSession由 app 启动恢复链消费（BootstrapService：开 = 回到退出前
 * 会话，关 = 懒播种新聊天态，两态都不建空会话）；
 * httpBody 由 app 启动时订阅、写入同步闸（HttpCaptureGate）供 OkHttp 拦截器同步读，
 * 决定抓包页是否采集响应体（含流式逐 chunk）；
 * 其余各项（autoScroll / haptic / navButton）仍仅「落盘、未接入」。
 */
data class PreferenceSettings(
    // 渲染
    val markdown: Boolean = true,
    val latex: Boolean = true,
    /** A 类 mermaid 图表富渲染门（偏码块围栏 ```mermaid；关 = 照旧源码卡）。 */
    val mermaid: Boolean = false,
    /** 正文原生 HTML 标签白名单（≠ 代码块 B 类；坑点 #15 两门各管各的，UI 文案区分「正文 HTML」）。 */
    val html: Boolean = false,
    /** B 类代码块 HTML 富渲染门（```html 围栏快照管线；关 = 照旧源码卡；出厂关 = 待裁 #6 裁定）。 */
    val richHtml: Boolean = false,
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
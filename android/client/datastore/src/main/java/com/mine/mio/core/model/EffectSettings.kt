package com.mine.mio.core.model

// 外观架构与侧边栏偏好聚合（0.0.2 Clean Break：气泡/头像涌动/消息动画/滚动回弹归属各 OS 风格包自治 tuningByStyleKit）：
// - UI 风格本体（styleKitId，空串交由 StylePackRegistry.resolve 归一至主风格）+ 各风格声明式微调（tuningByStyleKit）；
// - 跨 OS 通用侧边栏模式（Overlay / Push）。
data class EffectSettings(
    // 全局界面骨相风格 id（默认空串，解析边界在 StylePackRegistry.resolve 归一至主风格）
    val styleKitId: String = "",
    // 侧边栏模式：覆盖（滑入盖住内容）/ 挤压（内容层随抽屉进度缩小右移）
    val sidebarMode: SidebarMode = SidebarMode.Overlay,
    // 各 UI 风格独立记忆的声明式微调表（key = styleKitId -> tuningKey -> StyleTuningValue）
    val tuningByStyleKit: Map<String, Map<String, StyleTuningValue>> = emptyMap(),
)

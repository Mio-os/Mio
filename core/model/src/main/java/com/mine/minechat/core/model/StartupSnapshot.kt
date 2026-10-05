package com.mine.minechat.core.model

/**
 * 冷启动预填快照（2026-09-21 启动提速）：模型 / 助手 / 会话三指针 + restoreLastSession 开关
 * 的 SharedPreferences 镜像同步读结果，供 ChatSelection 构造期首帧预填（对齐 MR 冷启动
 * 「路由组合期同步读 lastConversationId」的零等待模式）。
 *
 * ⚠ 权威源仍是 DataStore：镜像只是只读缓存（写入时机 = 各指针落盘处顺写 + 每次冷启动
 * BootstrapService 以 DataStore 权威值回填）。镜像空白 / 漂移的最坏结果 = 该次启动退回
 * 旧异步恢复路径或首帧闪一下错态，随后被权威校验纠偏，无害。
 *
 * 默认值 = 全空指针 + 开关默认开（与 PreferenceSettings.restoreLastSession 默认一致），
 * 装机 / 升级后首启镜像未写入时读出即此默认，预填天然不生效。
 */
data class StartupSnapshot(
    val modelId: String = "",
    val assistantId: String = "",
    val sessionId: String = "",
    val restoreLastSession: Boolean = true,
)

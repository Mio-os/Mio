package com.mine.mio.core.model

import kotlinx.serialization.Serializable

// 冷启动预填快照：三指针 + restoreLastSession 开关的 SharedPreferences 镜像同步读结果，供 ChatSelection 首帧预填
// 权威源仍是 DataStore，镜像只是只读缓存（漂移最坏结果 = 退回旧异步恢复路径，随后被权威校验纠偏）
@Serializable
data class StartupSnapshot(
    val modelId: String = "",
    val assistantId: String = "",
    val sessionId: String = "",
    val restoreLastSession: Boolean = true,
)

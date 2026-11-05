package com.mine.minechat.core.model

// 工作区拓展配置（M6，只落工作区自己的 meta.json）：
// path 非空 ⇒ 工作根 = 该子集目录；否则 global ⇒ 共享存储根；两者都无 ⇒ 工作区 files/
data class WorkEnvExtension(
    val global: Boolean = false,
    val nativeShell: Boolean = false,
    val treeUri: String = "",
    val path: String = "",
) {
    // 是否处于拓展生效态（有子集或全局）
    val enabled: Boolean get() = global || path.isNotBlank()
}

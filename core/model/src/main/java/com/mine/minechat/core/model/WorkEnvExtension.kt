package com.mine.minechat.core.model

// 工作区的访问范围配置。Android 系统授权在解析挂载时检查。
data class WorkEnvExtension(
    val global: Boolean = false,
    val nativeShell: Boolean = false,
)

package com.mine.mio.core.container.process

import java.io.File

// 命令启动规格：由 Android 原生 / PRoot / 特权 ShellBackend 统一产出。
data class ShellLaunchSpec(
    val argv: List<String>,
    val env: Map<String, String> = emptyMap(),
    val workingDirectory: File? = null,
    val mode: String,
    val unsetEnv: Set<String> = emptySet(),
)

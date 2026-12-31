package com.mine.mio.core.model

import kotlinx.serialization.Serializable

// 容器的访问范围配置。Android 系统授权在解析挂载时检查。
@Serializable
data class ContainerExtension(
    val global: Boolean = false,
    val nativeShell: Boolean = false,
)

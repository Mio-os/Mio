package com.mine.mio.core.model

import kotlinx.serialization.Serializable

enum class NodeBackgroundSlot(val wire: String) {
    LANDSCAPE("landscape"),
    PORTRAIT("portrait"),
}

// 节点级云端背景配置与本地版本化缓存双槽路径（跨设备同步，支持横/竖屏互补回退）
@Serializable
data class NodeBackground(
    val mode: String = MODE_SOLID,
    val solidColor: String = "",
    val gradientId: String = "aurora",
    val imageOpacity: Float = 0.32f,
    val showOnLockScreen: Boolean = false,
    val hasLandscape: Boolean = false,
    val landscapePath: String = "",
    val landscapeVersion: String = "",
    val hasPortrait: Boolean = false,
    val portraitPath: String = "",
    val portraitVersion: String = "",
    val updatedAt: Long = 0L,
) {
    fun resolvedImagePath(isLandscape: Boolean): String = if (isLandscape) {
        landscapePath.ifBlank { portraitPath }
    } else {
        portraitPath.ifBlank { landscapePath }
    }

    companion object {
        const val MODE_SOLID = "solid"
        const val MODE_GRADIENT = "gradient"
        const val MODE_IMAGE = "image"
    }
}

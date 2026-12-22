package com.mine.mio.core.model

import kotlinx.serialization.Serializable

// 聊天背景外观偏好（全局共享，脱离助手绑定）：
// activeBackground 为当前启用图片（"" = 纯色底），savedBackgrounds 为用户已添加的备选图库，
// useGradientBackground 开启时优先渲染动态渐变，backgroundOpacity 控制图片透明度。
@Serializable
data class ChatBackgroundSettings(
    val activeBackground: String = "",
    val savedBackgrounds: List<String> = emptyList(),
    val useGradientBackground: Boolean = false,
    val backgroundOpacity: Float = 1.0f,
    // true = 优先跟随当前连接节点的云端双槽背景；false = 仅本机覆盖（保留本机相册与实况照片）
    val followNodeBackground: Boolean = true,
)

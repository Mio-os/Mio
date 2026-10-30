package com.mine.minechat.feature.voice.navigation

import androidx.navigation3.runtime.NavKey
import kotlinx.serialization.Serializable

/**
 * 语音服务页路由（入口：设置 › 功能配置 › 语音）。
 *
 * 页面管的是**云端语音服务的接入配置**（TTS / ASR 各一套 HTTP 端点），无可绑定参数。
 * 本地 ASR 模型接入后仍复用本路由——本地/云端只是同一配置里的一种「服务来源」，不另开页面。
 */
@Serializable
data object VoiceRoute : NavKey

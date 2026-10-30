package com.mine.minechat.feature.voice.navigation

import androidx.navigation3.runtime.NavKey
import kotlinx.serialization.Serializable

/**
 * 语音配置列表页路由（入口：设置 › 功能配置 › 语音）。
 *
 * 页面管的是**云端语音服务的接入配置列表**（TTS / ASR 各自多条），无可绑定参数。
 * 本地模型接入后仍复用本路由——本地/云端只是同一配置里的一种「服务来源」，不另开页面。
 */
@Serializable
data object VoiceRoute : NavKey

/**
 * 单条语音云配置的**详情/配置页**（与提供商详情同构）。
 *
 * [profileId] 定位配置；新建流程也走这里——先在列表页弹框只填名称，
 * 落库拿到 id 后再推本页继续填其余字段（用户令：新建 = 命名，配置 = 进来之后）。
 */
@Serializable
data class VoiceDetailRoute(val profileId: String) : NavKey

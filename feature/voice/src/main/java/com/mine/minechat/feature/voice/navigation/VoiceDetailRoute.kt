package com.mine.minechat.feature.voice.navigation

import androidx.navigation3.runtime.NavKey
import kotlinx.serialization.Serializable

// 单条语音配置的详情/配置页路由，profileId 定位配置。
@Serializable
data class VoiceDetailRoute(val profileId: String) : NavKey

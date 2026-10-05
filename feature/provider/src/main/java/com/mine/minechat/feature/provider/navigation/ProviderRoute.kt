package com.mine.minechat.feature.provider.navigation

import androidx.navigation3.runtime.NavKey
import kotlinx.serialization.Serializable

/** 提供商列表页 */
@Serializable
data object ProviderRoute : NavKey

/** 提供商详情；providerId 定位指定提供商 */
@Serializable
data class ProviderDetailRoute(val providerId: String) : NavKey
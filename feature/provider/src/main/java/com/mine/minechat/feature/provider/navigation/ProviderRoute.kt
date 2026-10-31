package com.mine.minechat.feature.provider.navigation

import androidx.navigation3.runtime.NavKey
import kotlinx.serialization.Serializable

/** 提供商列表页 */
@Serializable
data object ProviderRoute : NavKey

/** 提供商详情；providerId 定位指定提供商 */
@Serializable
data class ProviderDetailRoute(val providerId: String) : NavKey

/**
 * 模型新增/编辑子页：modelId 为 null = 新增，非空 = 编辑。
 * 类型（CHAT/IMAGE/…）始终可改——自动获取的模型类型是 wire 名启发式，必须允许用户纠正。
 */
@Serializable
data class ModelEditRoute(
    val providerId: String,
    val modelId: String? = null,
) : NavKey
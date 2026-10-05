package com.mine.minechat.feature.preset.navigation

import androidx.navigation3.runtime.NavKey
import kotlinx.serialization.Serializable

/** 预设列表页（全局，仅一处入口：设置页「服务配置」） */
@Serializable
data object PresetRoute : NavKey

/** 预设详情（条目编排 + 采样参数两页签）；presetId 定位预设 */
@Serializable
data class PresetDetailRoute(val presetId: String) : NavKey

/** 预设条目编辑器；entryIndex 定位预设内条目（PresetEntry.entryIndex） */
@Serializable
data class PresetEntryRoute(val presetId: String, val entryIndex: Int) : NavKey

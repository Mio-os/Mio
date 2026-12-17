package com.mine.mio.core.model

import kotlinx.serialization.Serializable

// 全局未分组显示正则的统一逻辑分组标识（与 Rust / Desktop 线缆一致）。
const val UNGROUPED_REGEX_GROUP_ID = "__UNGROUPED__"

// 正则组。ownerAssistantId 为空表示共享组，非空表示该助手的私有组。
@Serializable
data class RegexGroup(
    val id: String,
    val name: String,
    val scriptCount: Int = 0,
    val ownerAssistantId: String? = null,
)

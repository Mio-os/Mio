package com.mine.mio.core.model

import kotlinx.serialization.Serializable

// 正则组。ownerAssistantId 为空表示共享组，非空表示该助手的私有组。
@Serializable
data class RegexGroup(
    val id: String,
    val name: String,
    val scriptCount: Int = 0,
    val ownerAssistantId: String? = null,
)

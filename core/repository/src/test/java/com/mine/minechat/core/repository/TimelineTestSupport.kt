package com.mine.minechat.core.repository

import com.mine.minechat.core.database.entity.MessageEntity

/**
 * 消息树测试的行构造器（[TimelineFlattenTest] / [TimelineEdgeCaseTest] / [TimelineOracleTest] 共用）。
 * 默认值刻意取「自成一组、被选中」的最小行 —— 测试只写它真正关心的字段（对齐仓储写入时的默认形态）。
 */
internal fun testMsg(
    id: String,
    parent: String? = null,
    group: String? = id,
    version: Int = 0,
    selected: Boolean = true,
    createdAt: Long = 0L,
) = MessageEntity(
    id = id,
    sessionId = "s1",
    role = "User",
    parentId = parent,
    swipeGroupId = group,
    versionIndex = version,
    isSelected = selected,
    content = id,
    modelId = null,
    createdAt = createdAt,
)
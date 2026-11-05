package com.mine.minechat.core.repository

import com.mine.minechat.core.database.entity.MessageEntity

// 消息树测试的行构造器（三个 Timeline 测试共用）：默认值取「自成一组、被选中」的最小行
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
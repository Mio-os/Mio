package com.mine.mio.core.repository

import com.mine.mio.core.database.entity.MessageEntity

// 线性槽位测试的行构造器：默认单版本槽位，slotOrder 默认按 createdAt * SLOT_STEP 递增。
internal fun testMsg(
    id: String,
    slotId: String = id,
    slotOrder: Long? = null,
    version: Int = 0,
    selected: Boolean = true,
    createdAt: Long = 1L,
    role: String = "User",
) = MessageEntity(
    id = id,
    sessionId = "s1",
    role = role,
    slotId = slotId,
    slotOrder = slotOrder ?: (createdAt * SLOT_STEP),
    versionIndex = version,
    isSelected = selected,
    preview = id,
    modelId = null,
    createdAt = createdAt,
)

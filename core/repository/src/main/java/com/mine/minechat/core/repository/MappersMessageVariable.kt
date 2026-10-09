package com.mine.minechat.core.repository

import com.mine.minechat.core.database.entity.MessageVariableEntity
import com.mine.minechat.core.model.MessageVariable
import com.mine.minechat.core.model.VariableUpdateStatus

/*
 * MVU 变量映射（2026-10-09 自 `Mappers.kt` **拆出**：母文件彼时已 280 行、逼近 300 行硬门，
 * 本功能再添约 25 行必破门 —— 同 `MappersModel.kt` 的拆分先例）。
 *
 * 口径与 `Mappers.kt` 一致：枚举字段域模型是枚举、实体存 `.name` 字符串，解析失败回退默认值；
 * 时间戳属存储侧，由 [toEntity] 的入参补齐（默认现在）。
 */

internal fun MessageVariableEntity.toDomain() = MessageVariable(
    messageId = messageId,
    statData = statData,
    displayData = displayData,
    rawUpdate = rawUpdate,
    initializedLorebooks = initializedLorebooks,
    // 回读不出的字面量（旧版写入 / 手改库）回退 NoCommands = 「本楼没有更新」，与库里 `""` 同义；
    // 真·解析失败另有 ParseError 字面量，不会被这条回退吃掉。
    status = runCatching { VariableUpdateStatus.valueOf(updateStatus) }
        .getOrDefault(VariableUpdateStatus.NoCommands),
    isSnapshot = isSnapshot,
    engineVersion = engineVersion,
)

internal fun MessageVariable.toEntity(updatedAt: Long = System.currentTimeMillis()) = MessageVariableEntity(
    messageId = messageId,
    statData = statData,
    displayData = displayData,
    rawUpdate = rawUpdate,
    initializedLorebooks = initializedLorebooks,
    updateStatus = status.name,
    isSnapshot = isSnapshot,
    engineVersion = engineVersion,
    updatedAt = updatedAt,
)
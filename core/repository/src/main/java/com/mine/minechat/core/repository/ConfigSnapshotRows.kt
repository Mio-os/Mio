package com.mine.minechat.core.repository

import com.mine.minechat.core.database.entity.ConfigSnapshotEntity
import com.mine.minechat.core.model.ConfigScope
import com.mine.minechat.core.model.SessionConfig

/**
 * 配置层表行 ↔ 领域快照（2026-10-26 配置层表落地）：**唯一**编解码通道，三层（GLOBAL/ASSISTANT/SESSION）
 * 共用同一份 payload schema（`SessionConfig` 整包 JSON）。
 *
 * 主键口径 = `"<scope>:<ownerId>"`：跨 scope 的 ownerId 可能撞（都是 UUID），主键必须全局唯一。
 * 编解码本体仍住 `MappersCodec`（`toColumnString` / `configFromColumn`，坏 JSON 落 W 哨兵回 null）。
 */
internal fun SessionConfig.toConfigRow(
    scope: ConfigScope,
    ownerId: String,
    updatedAt: Long = System.currentTimeMillis(),
): ConfigSnapshotEntity = ConfigSnapshotEntity(
    id = "${scope.name}:$ownerId",
    scope = scope.name,
    ownerId = ownerId,
    payload = toColumnString(),
    updatedAt = updatedAt,
)

/** 存行 → 领域快照（坏 JSON / 空 payload = null = 「未落库态」哨兵，绝不静默换默认值）。 */
internal fun ConfigSnapshotEntity.toSessionConfig(): SessionConfig? = payload.configFromColumn(ownerId)

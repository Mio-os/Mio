package com.mine.minechat.core.database.entity

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey

/**
 * **配置层表**（2026-10-26 落地，主库 v41）：按 `(scope, owner_id)` 一格一行，payload = `SessionConfig`
 * 整包 JSON。三层共表共用一份 schema（见 `core:model` 的 `ConfigScope`）：
 * `GLOBAL`（出厂种子，owner_id = ""）/ `ASSISTANT`（助手级）/ `SESSION`（会话级，运行期唯一真相源）。
 *
 * 为什么一张表而不是三张：三层是**同一个值集合的不同作用域**，读写口、幂等、编解码、键清单只该有一份
 * （此前「助手散列列 + 会话一列 JSON」两套形状，正是快照写错数据源那类 bug 的温床）。
 *
 * [id] 用 `"<scope>:<ownerId>"`：跨 scope 的 ownerId 可能撞（都是 UUID），主键必须全局唯一。
 * 唯一索引 `(scope, owner_id)` 保证同层同主只有一行（`ConfigSnapshotDao.upsert` 以 id 覆盖写）。
 */
@Entity(
    tableName = "config_snapshot",
    indices = [Index(value = ["scope", "owner_id"], unique = true)],
)
data class ConfigSnapshotEntity(
    @PrimaryKey val id: String,
    /** [com.mine.minechat.core.model.ConfigScope] 的 name（GLOBAL / ASSISTANT / SESSION）。 */
    val scope: String,
    @ColumnInfo(name = "owner_id") val ownerId: String,
    /** `SessionConfig` 整包 JSON（快照语义：整包冻结，不做「等于默认就省略」的稀疏存储）。 */
    val payload: String,
    /** payload 结构版本（将来演进可读；预览期口径仍是 bump + 清库）。 */
    @ColumnInfo(name = "schema_ver") val schemaVer: Int = 1,
    @ColumnInfo(name = "updated_at") val updatedAt: Long = 0L,
)

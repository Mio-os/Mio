package com.mine.minechat.core.database.entity

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey

// 配置层表 `config_snapshot`：按 (scope, owner_id) 一格一行，payload = SessionConfig 整包 JSON。
// 三层共表：GLOBAL（出厂种子）/ ASSISTANT / SESSION；id = "<scope>:<ownerId>"，唯一索引保证同层同主一行。
@Entity(
    tableName = "config_snapshot",
    indices = [Index(value = ["scope", "owner_id"], unique = true)],
)
data class ConfigSnapshotEntity(
    @PrimaryKey val id: String,
    // ConfigScope 的 name（GLOBAL / ASSISTANT / SESSION）。
    val scope: String,
    @ColumnInfo(name = "owner_id") val ownerId: String,
    // SessionConfig 整包 JSON（快照语义：整包冻结，不做稀疏存储）。
    val payload: String,
    // payload 结构版本。
    @ColumnInfo(name = "schema_ver") val schemaVer: Int = 1,
    @ColumnInfo(name = "updated_at") val updatedAt: Long = 0L,
)

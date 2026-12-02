package com.mine.mio.core.database.entity

import androidx.room.ColumnInfo
import androidx.room.Entity

// 服务端业务设置键值对（由原 ToolSettingsDataStore 与 ToolDescriptionDataStore 迁入 mio.db，多端 Server 共享）。
// 复合主键 (namespace, key) 左前缀已覆盖按 namespace 查询，无需额外单列索引。
@Entity(
    tableName = "server_setting",
    primaryKeys = ["namespace", "key"],
)
data class ServerSettingEntity(
    val namespace: String,
    val key: String,
    val value: String,
    @ColumnInfo(name = "updated_at") val updatedAt: Long = 0L,
)

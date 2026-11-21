package com.mine.minechat.core.database.entity

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.PrimaryKey

// 流程图实体，表 `flow`：单一真相 = payload（FlowGraph 整包 JSON），表列只存主键与时间戳。
@Entity(tableName = "flow")
data class FlowEntity(
    @PrimaryKey val id: String,
    val payload: String,
    @ColumnInfo(name = "created_at") val createdAt: Long = 0L,
    @ColumnInfo(name = "updated_at") val updatedAt: Long = 0L,
)

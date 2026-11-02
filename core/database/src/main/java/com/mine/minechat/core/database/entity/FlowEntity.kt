package com.mine.minechat.core.database.entity

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.PrimaryKey

/**
 * 流程图实体，表 `flow`（#65 M0；v46 清库新建）。
 *
 * **单一真相 = [payload]**：`FlowGraph` 整包 JSON（id/名称/描述/节点/边全在里面）；
 * 表列只存投影时间戳与主键——列表页要展示名称也是解码 payload 得来，不在表列存第二份
 * （同 `config_snapshot.payload` 口径：同一事实两个存储点 = 迟早分叉）。
 * 坏 JSON 读侧回 null 跳过（记 W），绝不静默换默认值。
 */
@Entity(tableName = "flow")
data class FlowEntity(
    @PrimaryKey val id: String,
    val payload: String,
    @ColumnInfo(name = "created_at") val createdAt: Long = 0L,
    @ColumnInfo(name = "updated_at") val updatedAt: Long = 0L,
)

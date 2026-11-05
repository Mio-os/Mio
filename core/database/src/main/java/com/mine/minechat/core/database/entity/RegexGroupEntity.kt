package com.mine.minechat.core.database.entity

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.PrimaryKey

// 全局正则组实体，表 `regex_groups`：成员关系走 regex_scripts.group_id；删组由仓库层事务级联删组内脚本。
@Entity(tableName = "regex_groups")
data class RegexGroupEntity(
    @PrimaryKey val id: String,
    val name: String,
    @ColumnInfo(name = "created_at") val createdAt: Long = 0L,
    @ColumnInfo(name = "updated_at") val updatedAt: Long = 0L,
)

package com.mine.minechat.core.database.entity

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.PrimaryKey

/**
 * 全局正则组实体，表 `regex_groups`（组概念仅 GLOBAL 作用域，见 design 决策）。
 *
 * 成员关系走 `regex_scripts.group_id` 列（不学 MR 的 regex_ids_json 有序数组冗余双机制）；
 * 删组 = 组内脚本同生共死，由仓库层事务级联删除（`group_id` 列不声明 FK——SQLite
 * ALTER TABLE 加列无法补 FK 约束，重建表又会踩 RENAME 改写子表 FK 引用的坑）。
 */
@Entity(tableName = "regex_groups")
data class RegexGroupEntity(
    @PrimaryKey val id: String,
    val name: String,
    @ColumnInfo(name = "created_at") val createdAt: Long = 0L,
    @ColumnInfo(name = "updated_at") val updatedAt: Long = 0L,
)

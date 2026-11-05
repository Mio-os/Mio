package com.mine.minechat.core.database.entity

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index

// 助手 ↔ 全局正则脚本 多对多引用连接表：双 FK 级联删；sortOrder = 引用顺序（组装时按此序合并）。
@Entity(
    tableName = "assistant_regex_script",
    primaryKeys = ["assistant_id", "script_id"],
    foreignKeys = [
        ForeignKey(
            entity = AssistantEntity::class,
            parentColumns = ["id"],
            childColumns = ["assistant_id"],
            onDelete = ForeignKey.CASCADE,
        ),
        ForeignKey(
            entity = RegexScriptEntity::class,
            parentColumns = ["id"],
            childColumns = ["script_id"],
            onDelete = ForeignKey.CASCADE,
        ),
    ],
    indices = [Index("script_id")],
)
data class AssistantRegexScriptEntity(
    @ColumnInfo(name = "assistant_id") val assistantId: String,
    @ColumnInfo(name = "script_id") val scriptId: String,
    @ColumnInfo(name = "sort_order") val sortOrder: Int = 0,
)

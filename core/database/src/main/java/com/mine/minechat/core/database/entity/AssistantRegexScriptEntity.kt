package com.mine.minechat.core.database.entity

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index

/**
 * 助手 ↔ 全局正则脚本 引用连接表，表 `assistant_regex_script`（多对多，见 design/功能/ST组装管线/方案.md §3.3）。
 *
 * 只承载「助手引用了哪些**全局**正则」；助手**私有**正则靠 `regex_scripts.owner_assistant_id` 直接归属，不走此表。
 * 复合主键 (assistant_id, script_id)；双 FK 级联：删助手 / 删全局正则 → 引用行消失（不留悬空 id）。
 * [sortOrder] = 引用顺序（组装时按此序合并全局正则）。
 */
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

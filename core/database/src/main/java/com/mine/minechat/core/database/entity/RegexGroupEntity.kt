package com.mine.minechat.core.database.entity

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.PrimaryKey

@Entity(
    tableName = "regex_groups",
    foreignKeys = [
        ForeignKey(entity = AssistantEntity::class, parentColumns = ["id"], childColumns = ["owner_assistant_id"], onDelete = ForeignKey.CASCADE),
    ],
    indices = [Index(value = ["owner_assistant_id"], unique = true)],
)
data class RegexGroupEntity(
    @PrimaryKey val id: String,
    val name: String,
    @ColumnInfo(name = "owner_assistant_id") val ownerAssistantId: String? = null,
    @ColumnInfo(name = "created_at") val createdAt: Long = 0L,
    @ColumnInfo(name = "updated_at") val updatedAt: Long = 0L,
)

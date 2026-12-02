package com.mine.mio.core.database.entity

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.PrimaryKey

// 会话级工具权限记录（由原 SessionPermissionDataStore 迁入 mio.db）：随会话级联删除，彻底免手动孤儿清扫。
@Entity(
    tableName = "session_permission",
    foreignKeys = [
        ForeignKey(
            entity = SessionEntity::class,
            parentColumns = ["id"],
            childColumns = ["session_id"],
            onDelete = ForeignKey.CASCADE,
        ),
    ],
)
data class SessionPermissionEntity(
    @PrimaryKey @ColumnInfo(name = "session_id") val sessionId: String,
    // PLANNED | FULL
    val mode: String,
    @ColumnInfo(name = "grant_id") val grantId: String = "",
    @ColumnInfo(name = "updated_at") val updatedAt: Long = 0L,
) {
    companion object {
        const val MODE_PLANNED = "PLANNED"
        const val MODE_FULL = "FULL"
    }
}

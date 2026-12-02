package com.mine.mio.core.database.entity

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey

// 服务端媒体生成配置（由原 AdvancedImageProfileStore 与 VideoProfileStore 合并迁入 mio.db）。
@Entity(
    tableName = "media_profile",
    indices = [Index("kind")],
)
data class MediaProfileEntity(
    @PrimaryKey val id: String,
    // IMAGE | VIDEO
    val kind: String,
    @ColumnInfo(name = "payload_json") val payloadJson: String,
    @ColumnInfo(name = "updated_at") val updatedAt: Long = 0L,
) {
    companion object {
        const val KIND_IMAGE = "IMAGE"
        const val KIND_VIDEO = "VIDEO"
    }
}

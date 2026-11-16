package com.mine.minechat.core.database.entity

import androidx.room.ColumnInfo
import androidx.room.Entity

@Entity(tableName = "agent_config", primaryKeys = ["scope", "owner_id"])
data class AgentConfigEntity(
    val scope: String,
    @ColumnInfo(name = "owner_id") val ownerId: String,
    @ColumnInfo(name = "overrides_json") val overridesJson: String = "{}",
    @ColumnInfo(name = "baseline_json") val baselineJson: String? = null,
    @ColumnInfo(name = "baseline_source_json") val baselineSourceJson: String? = null,
    @ColumnInfo(name = "schema_ver") val schemaVer: Int = 1,
    @ColumnInfo(name = "updated_at") val updatedAt: Long = 0L,
)

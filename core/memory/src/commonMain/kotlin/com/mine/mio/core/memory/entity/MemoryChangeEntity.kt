package com.mine.mio.core.memory.entity

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey

@Entity(
    tableName = "memory_changes",
    indices = [
        Index("scope_type", "scope_id", "at"),
        Index("run_id"),
        Index("lineage"),
        Index("source_session", "source_message"),
        Index("scope_type", "scope_id", "category", "file_name", "fact_key"),
    ],
)
data class MemoryChangeEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    @ColumnInfo(name = "run_id") val runId: String,
    val at: Long,
    @ColumnInfo(name = "scope_type") val scopeType: String,
    @ColumnInfo(name = "scope_id") val scopeId: String,
    val category: String,
    @ColumnInfo(name = "file_name") val fileName: String,
    val operation: String,
    val summary: String,
    @ColumnInfo(name = "fact_key") val factKey: String,
    @ColumnInfo(name = "source_session") val sourceSession: String,
    @ColumnInfo(name = "source_message") val sourceMessage: String,
    @ColumnInfo(name = "source_file") val sourceFile: String,
    val lineage: String,
    @ColumnInfo(name = "source_at") val sourceAt: Long,
    val forgotten: Boolean = false,
)

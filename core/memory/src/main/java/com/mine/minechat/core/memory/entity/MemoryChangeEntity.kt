package com.mine.minechat.core.memory.entity

import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey

@Entity(tableName = "memory_changes", indices = [
    Index("scopeType", "scopeId", "at"), Index("runId"), Index("lineage"), Index("sourceSession", "sourceMessage"),
    Index("scopeType", "scopeId", "category", "fileName", "factKey"),
])
data class MemoryChangeEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val runId: String,
    val at: Long,
    val scopeType: String,
    val scopeId: String,
    val category: String,
    val fileName: String,
    val operation: String,
    val summary: String,
    val factKey: String,
    val sourceSession: String,
    val sourceMessage: String,
    val sourceFile: String,
    val lineage: String,
    val sourceAt: Long,
    val forgotten: Boolean = false,
)

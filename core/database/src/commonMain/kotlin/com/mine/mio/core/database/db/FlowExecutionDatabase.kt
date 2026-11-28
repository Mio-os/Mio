package com.mine.mio.core.database.db

import androidx.room.ConstructedBy
import androidx.room.Dao
import androidx.room.Database
import androidx.room.Entity
import androidx.room.Insert
import androidx.room.Index
import androidx.room.OnConflictStrategy
import androidx.room.PrimaryKey
import androidx.room.Query
import androidx.room.RoomDatabase
import androidx.room.RoomDatabaseConstructor
import kotlinx.coroutines.flow.Flow

@Entity(tableName = "flow_execution", indices = [Index(value = ["sessionId", "startedAt"])])
data class FlowExecutionEntity(
    @PrimaryKey val id: String,
    val sessionId: String,
    val startedAt: Long,
    val payload: String,
)

@Entity(tableName = "flow_event", indices = [Index(value = ["runId"])])
data class FlowExecutionEventEntity(
    @PrimaryKey(autoGenerate = true) val sequence: Long = 0,
    val runId: String,
    val type: String,
    val payload: String,
    val timestamp: Long,
)

@Dao
interface FlowExecutionDao {
    @Query("SELECT * FROM flow_execution WHERE sessionId = :sessionId ORDER BY startedAt DESC")
    fun observe(sessionId: String): Flow<List<FlowExecutionEntity>>
    @Query("SELECT * FROM flow_execution WHERE id = :id")
    suspend fun get(id: String): FlowExecutionEntity?
    @Query("SELECT * FROM flow_execution")
    suspend fun all(): List<FlowExecutionEntity>
    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun put(entity: FlowExecutionEntity)
    @Insert
    suspend fun event(entity: FlowExecutionEventEntity)
    @Query("DELETE FROM flow_execution WHERE id = :id")
    suspend fun delete(id: String)
    @Query("DELETE FROM flow_event WHERE runId = :id")
    suspend fun deleteEvents(id: String)
}

// 试验运行存档独立桶：不修改主库 schema，切回旧 APK 时保留全部原始数据。
@Database(entities = [FlowExecutionEntity::class, FlowExecutionEventEntity::class], version = 1, exportSchema = false)
@ConstructedBy(FlowExecutionDatabaseConstructor::class)
abstract class FlowExecutionDatabase : RoomDatabase() {
    abstract fun executions(): FlowExecutionDao
}

@Suppress("NO_ACTUAL_FOR_EXPECT")
expect object FlowExecutionDatabaseConstructor : RoomDatabaseConstructor<FlowExecutionDatabase> {
    override fun initialize(): FlowExecutionDatabase
}

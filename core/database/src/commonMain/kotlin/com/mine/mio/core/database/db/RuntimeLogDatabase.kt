package com.mine.mio.core.database.db

import androidx.room.ConstructedBy
import androidx.room.Dao
import androidx.room.Database
import androidx.room.Entity
import androidx.room.Index
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.PrimaryKey
import androidx.room.Query
import androidx.room.RoomDatabase
import androidx.room.RoomDatabaseConstructor
import com.mine.mio.core.database.dao.AutomationRunDao
import com.mine.mio.core.database.entity.AutomationRunEntity
import kotlinx.coroutines.flow.Flow

@Entity(tableName = "flow_execution", indices = [Index(value = ["sessionId", "startedAt"]), Index("startedAt")])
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

    // 运行轨迹自动裁剪：删过期记录与超出上限的旧记录，并回收无主事件行。
    @Query("DELETE FROM flow_execution WHERE startedAt < :cutoff")
    suspend fun deleteOlderThan(cutoff: Long)

    @Query("DELETE FROM flow_execution WHERE id NOT IN (SELECT id FROM flow_execution ORDER BY startedAt DESC LIMIT :keepCount)")
    suspend fun trimToLatest(keepCount: Int)

    @Query("DELETE FROM flow_event WHERE NOT EXISTS (SELECT 1 FROM flow_execution WHERE flow_execution.id = flow_event.runId)")
    suspend fun deleteOrphanEvents()
}

// 运行轨迹独立桶（runtime.db）：收拢流程执行事件与自动化运行记录，与核心业务主库解耦、自动裁剪、默认不进热备份。
@Database(
    entities = [
        FlowExecutionEntity::class,
        FlowExecutionEventEntity::class,
        AutomationRunEntity::class,
    ],
    version = 1,
    exportSchema = true,
)
@ConstructedBy(RuntimeLogDatabaseConstructor::class)
abstract class RuntimeLogDatabase : RoomDatabase() {
    abstract fun executions(): FlowExecutionDao
    abstract fun automationRuns(): AutomationRunDao
}

@Suppress("NO_ACTUAL_FOR_EXPECT")
expect object RuntimeLogDatabaseConstructor : RoomDatabaseConstructor<RuntimeLogDatabase> {
    override fun initialize(): RuntimeLogDatabase
}

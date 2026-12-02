package com.mine.mio.core.database.db

import androidx.room.ColumnInfo
import androidx.room.ConstructedBy
import androidx.room.Dao
import androidx.room.Database
import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.Insert
import androidx.room.PrimaryKey
import androidx.room.Query
import androidx.room.RoomDatabase
import androidx.room.RoomDatabaseConstructor
import androidx.room.Upsert
import com.mine.mio.core.database.dao.AutomationRunDao
import com.mine.mio.core.database.entity.AutomationRunEntity
import kotlinx.coroutines.flow.Flow

@Entity(
    tableName = "flow_execution",
    indices = [Index(value = ["session_id", "started_at"]), Index("started_at")],
)
data class FlowExecutionEntity(
    @PrimaryKey val id: String,
    @ColumnInfo(name = "session_id") val sessionId: String,
    @ColumnInfo(name = "started_at") val startedAt: Long,
    val payload: String,
)

@Entity(
    tableName = "flow_event",
    foreignKeys = [
        ForeignKey(
            entity = FlowExecutionEntity::class,
            parentColumns = ["id"],
            childColumns = ["run_id"],
            onDelete = ForeignKey.CASCADE,
        ),
    ],
    indices = [Index(value = ["run_id"])],
)
data class FlowExecutionEventEntity(
    @PrimaryKey(autoGenerate = true) val sequence: Long = 0,
    @ColumnInfo(name = "run_id") val runId: String,
    val type: String,
    val payload: String,
    val timestamp: Long,
)

@Dao
interface FlowExecutionDao {
    @Query("SELECT * FROM flow_execution WHERE session_id = :sessionId ORDER BY started_at DESC")
    fun observe(sessionId: String): Flow<List<FlowExecutionEntity>>

    @Query("SELECT * FROM flow_execution WHERE id = :id")
    suspend fun get(id: String): FlowExecutionEntity?

    @Query("SELECT * FROM flow_execution")
    suspend fun all(): List<FlowExecutionEntity>

    // 必须用 @Upsert（ON CONFLICT DO UPDATE），禁止 INSERT OR REPLACE：
    // 否则 SQLite 删旧行会触发 flow_event 外键 CASCADE 把历史事件清空。
    @Upsert
    suspend fun put(entity: FlowExecutionEntity)

    @Insert
    suspend fun event(entity: FlowExecutionEventEntity)

    @Query("SELECT * FROM flow_event WHERE run_id = :id ORDER BY sequence ASC")
    suspend fun events(id: String): List<FlowExecutionEventEntity>

    @Query("DELETE FROM flow_execution WHERE id = :id")
    suspend fun delete(id: String)

    // 运行轨迹自动裁剪：删过期记录与超出上限的旧记录（关联 flow_event 由外键级联回收）。
    @Query("DELETE FROM flow_execution WHERE started_at < :cutoff")
    suspend fun deleteOlderThan(cutoff: Long)

    @Query("DELETE FROM flow_execution WHERE id NOT IN (SELECT id FROM flow_execution ORDER BY started_at DESC LIMIT :keepCount)")
    suspend fun trimToLatest(keepCount: Int)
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

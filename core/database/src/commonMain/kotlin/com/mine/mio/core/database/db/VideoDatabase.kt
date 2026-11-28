package com.mine.mio.core.database.db

import androidx.room.*
import kotlinx.coroutines.flow.Flow

// 一行对应一次操作及其唯一作品，发布同时更新状态与元数据。
@Entity(tableName = "video_task", indices = [Index(value = ["owner", "operation"], unique = true), Index("nextAt")])
data class VideoRow(
    @PrimaryKey val id: String, val owner: String, val operation: String, val prompt: String,
    val profile: String, val profileName: String, val phase: String, val updated: Long,
    val remoteId: String = "", val detail: String = "", val durationMs: Long = 0,
    val nextAt: Long? = null, val attempts: Int = 0, val width: Int = 0, val height: Int = 0,
)

@Dao interface VideoDao {
    @Query("SELECT * FROM video_task WHERE id=:id") fun observeTask(id: String): Flow<VideoRow?>
    @Insert(onConflict = OnConflictStrategy.IGNORE) suspend fun insert(row: VideoRow): Long
    @Query("SELECT * FROM video_task WHERE id=:id") suspend fun get(id: String): VideoRow?
    @Query("SELECT * FROM video_task WHERE owner=:owner AND operation=:operation")
    suspend fun operation(owner: String, operation: String): VideoRow?
    @Query("SELECT * FROM video_task WHERE phase != 'DELETED' ORDER BY updated DESC")
    fun observe(): Flow<List<VideoRow>>
    @Query("SELECT * FROM video_task WHERE nextAt <= :now ORDER BY nextAt, updated LIMIT 1")
    suspend fun due(now: Long): VideoRow?
    @Query("SELECT MIN(nextAt) FROM video_task") fun next(): Flow<Long?>
    @Update suspend fun update(row: VideoRow)
}

@Database(entities = [VideoRow::class], version = 1, exportSchema = false)
@ConstructedBy(VideoDatabaseConstructor::class)
abstract class VideoDatabase : RoomDatabase() {
    abstract fun tasks(): VideoDao
}

@Suppress("NO_ACTUAL_FOR_EXPECT")
expect object VideoDatabaseConstructor : RoomDatabaseConstructor<VideoDatabase> {
    override fun initialize(): VideoDatabase
}

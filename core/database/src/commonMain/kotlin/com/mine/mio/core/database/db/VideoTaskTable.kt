package com.mine.mio.core.database.db

import androidx.room.Dao
import androidx.room.Entity
import androidx.room.Index
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.PrimaryKey
import androidx.room.Query
import androidx.room.Update
import kotlinx.coroutines.flow.Flow

// 视频生成任务行（已由旧独立 video.db 并入主库 mio.db）：一行对应一次操作及其唯一作品。
@Entity(
    tableName = "video_task",
    indices = [Index(value = ["owner", "operation"], unique = true), Index("nextAt")],
)
data class VideoRow(
    @PrimaryKey val id: String,
    val owner: String,
    val operation: String,
    val prompt: String,
    val profile: String,
    val profileName: String,
    val phase: String,
    val updated: Long,
    val remoteId: String = "",
    val detail: String = "",
    val durationMs: Long = 0,
    val nextAt: Long? = null,
    val attempts: Int = 0,
    val width: Int = 0,
    val height: Int = 0,
)

@Dao
interface VideoDao {
    @Query("SELECT * FROM video_task WHERE id=:id")
    fun observeTask(id: String): Flow<VideoRow?>

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insert(row: VideoRow): Long

    @Query("SELECT * FROM video_task WHERE id=:id")
    suspend fun get(id: String): VideoRow?

    @Query("SELECT * FROM video_task WHERE owner=:owner AND operation=:operation")
    suspend fun operation(owner: String, operation: String): VideoRow?

    @Query("SELECT * FROM video_task WHERE phase != 'DELETED' ORDER BY updated DESC")
    fun observe(): Flow<List<VideoRow>>

    @Query("SELECT * FROM video_task WHERE nextAt <= :now ORDER BY nextAt, updated LIMIT 1")
    suspend fun due(now: Long): VideoRow?

    @Query("SELECT MIN(nextAt) FROM video_task")
    fun next(): Flow<Long?>

    @Update
    suspend fun update(row: VideoRow)
}

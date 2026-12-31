package com.mine.mio.core.domain.generation

import com.mine.mio.core.model.generation.VideoProfile
import java.io.File
import java.io.IOException
import kotlinx.coroutines.flow.Flow

enum class VideoPhase(val label: String) {
    PENDING("待提交"), SUBMITTING("提交中"), UNKNOWN("提交结果待核实"), QUEUED("已受理"),
    RUNNING("生成中"), DOWNLOADING("正在保存"), PAUSED("需要处理"), FAILED("失败"),
    CANCELLED("已取消"), EXPIRED("已过期"), DONE("已保存"), DELETING("正在删除"), DELETED("已删除")
}

data class VideoTask(
    val id: String, val owner: String, val prompt: String, val profileName: String,
    val phase: VideoPhase, val detail: String, val updated: Long, val durationMs: Long,
    val width: Int = 0, val height: Int = 0,
) {
    val reference get() = if (phase == VideoPhase.DONE) "mio-video://v1/$id" else null
}

interface VideoGenerationService {
    val tasks: Flow<List<VideoTask>>
    fun observe(id: String): Flow<VideoTask?>
    suspend fun submit(profileId: String, prompt: String, owner: String, operation: String): VideoTask
    suspend fun offer(id: String): com.mine.mio.core.comfy.ComfyOffer? = null
    suspend fun workflow(profileId: String): com.mine.mio.core.comfy.ComfyWorkflow? = null
    suspend fun submitBound(profileId: String, prompt: String, owner: String, operation: String,
        arguments: kotlinx.serialization.json.JsonObject, offer: com.mine.mio.core.comfy.ComfyOffer? = null): VideoTask = submit(profileId, prompt, owner, operation)
    suspend fun find(id: String, owner: String): VideoTask?
    suspend fun stopTracking(id: String)
    suspend fun resume(id: String)
    suspend fun removeWork(id: String)
    fun file(task: VideoTask): File?
}

data class RemoteVideo(val phase: VideoPhase, val download: String? = null, val errorCode: String = "")
class VideoHttpFailure(val status: Int, val detail: String = "") : IOException(detail.ifBlank { "HTTP $status" })

interface VideoGateway {
    suspend fun create(profile: VideoProfile, key: String, prompt: String): String
    suspend fun createBound(profile: VideoProfile, key: String, prompt: String, args: kotlinx.serialization.json.JsonObject, requestId: String) =
        create(profile, key, prompt)
    suspend fun downloadFor(profile: VideoProfile, key: String, url: String, destination: File) = download(url, destination)
    suspend fun query(profile: VideoProfile, key: String, remoteId: String): RemoteVideo
    suspend fun download(url: String, destination: File)
}


/** Serializes video file/index transitions with full-device snapshots and restores. */
object VideoMaintenance {
    val lock = kotlinx.coroutines.sync.Mutex()
    // 文件读写与恢复替换共用短锁；查询不等待生成网络请求。写入锁序固定为 lock → imageRecords。
    val imageRecords = kotlinx.coroutines.sync.Mutex()
}

package com.mine.mio.core.repository.generation

import com.mine.mio.core.database.db.VideoDao
import com.mine.mio.core.database.db.VideoRow
import com.mine.mio.core.domain.generation.*
import com.mine.mio.core.domain.repository.VideoProfileRepository
import com.mine.mio.core.model.generation.VideoProfile
import java.io.IOException
import java.util.UUID
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.*
import com.mine.mio.core.model.generation.VideoProtocol

/** The application and JobService share this single consumer of the durable queue. */
class VideoTasks internal constructor(
    private val db: VideoDao, private val profiles: VideoProfileRepository, private val gateway: VideoGateway,
    private val works: VideoWorkFiles, private val graphs: ComfyWorkflowStore? = null,
    private val now: () -> Long = System::currentTimeMillis,
) : VideoGenerationService {
    private val gate = VideoMaintenance.lock
    val next = db.next()
    override fun observe(id: String) = db.observeTask(id).map { it?.view() }
    override val tasks = db.observe().map { rows -> rows.map { it.view() } }

    override suspend fun submit(profileId: String, prompt: String, owner: String, operation: String): VideoTask =
        submitBound(profileId, prompt, owner, operation, buildJsonObject { put("prompt", prompt) })

    override suspend fun offer(id: String) = profiles.access(id)?.profile?.let { p -> p.workflow?.let { com.mine.mio.core.comfy.ComfyOffer(p.id,p.baseUrl,it) } }
    override suspend fun workflow(profileId: String) = profiles.access(profileId)?.profile?.workflow
    override suspend fun submitBound(profileId: String, prompt: String, owner: String, operation: String, arguments: JsonObject, offer: com.mine.mio.core.comfy.ComfyOffer?): VideoTask {
        db.operation(owner, operation)?.let { return it.view() }
        require(owner.isNotBlank() && operation.isNotBlank()) { "缺少提示词或调用身份" }
        val access = profiles.access(profileId)
        require(access != null && (access.profile.protocol == VideoProtocol.COMFYUI || access.apiKey.isNotBlank())) { "请选择已填写密钥的视频配置" }
        require(access.profile.baseUrl.isNotBlank()) { "请填写此视频配置的 API 地址" }
        require(access.profile.protocol == VideoProtocol.COMFYUI || access.profile.wireId.isNotBlank()) { "请填写此视频配置的请求模型标识" }
        require(offer == null || (offer.profileId == profileId && offer.baseUrl == access.profile.baseUrl && access.profile.protocol == VideoProtocol.COMFYUI)) { "视频实例已更换，请重新选择配置" }
        val snapshot = if (access.profile.protocol == VideoProtocol.COMFYUI) {
            val flow = requireNotNull(offer?.graph ?: access.profile.workflow).forSubmission()
            flow.compile(arguments)
            val record = Json.encodeToJsonElement(access.profile.copy(workflow=flow)).jsonObject
            buildJsonObject { put("profile", graphs?.archive(record) ?: record); put("args", arguments) }.toString()
        } else {
            require(prompt.isNotBlank()) { "请输入视频描述" }
            Json.encodeToString(access.profile)
        }
        val row = VideoRow(UUID.randomUUID().toString(), owner, operation, prompt.trim(), snapshot,
            access.profile.name, VideoPhase.PENDING.name, now(), nextAt = now())
        gate.withLock { db.insert(row) }
        return requireNotNull(db.operation(owner, operation)).view()
    }

    override suspend fun find(id: String, owner: String) = db.get(id)?.takeIf { it.owner == owner }?.view()
    override fun file(task: VideoTask) = task.reference?.let { works.file(UUID.fromString(task.id).toString()) }

    override suspend fun stopTracking(id: String) = gate.withLock {
        val row = db.get(id) ?: return@withLock
        if (row.nextAt != null && row.phase !in setOf(VideoPhase.SUBMITTING.name, VideoPhase.DELETING.name))
            save(row, VideoPhase.PAUSED, "已停止本地跟踪")
        Unit
    }

    override suspend fun resume(id: String) = gate.withLock {
        val row = db.get(id) ?: return@withLock
        if (row.phase == VideoPhase.PAUSED.name)
            save(row, if (row.remoteId.isEmpty()) VideoPhase.PENDING else VideoPhase.QUEUED, delay = 0)
    }

    override suspend fun removeWork(id: String) = gate.withLock {
        val row = db.get(id) ?: return@withLock
        if (row.phase == VideoPhase.DONE.name) save(row, VideoPhase.DELETING, delay = 0)
    }

    suspend fun processDue(online: Boolean = true): Boolean = withContext(Dispatchers.IO) {
        gate.withLock {
            val row = db.due(now()) ?: return@withLock false
            if (!online && row.phase in setOf("PENDING", "QUEUED", "RUNNING", "DOWNLOADING") &&
                !works.file(row.id).isFile) {
                db.update(row.copy(nextAt = now() + 15000, detail = "等待网络连接"))
                return@withLock true
            }
            process(row)
            true
        }
    }

    private suspend fun process(row: VideoRow) {
        val phase = VideoPhase.valueOf(row.phase)
        if (phase == VideoPhase.SUBMITTING) {
            if (row.remoteId.isNotEmpty()) save(row, VideoPhase.QUEUED, delay = 0)
            else save(row, VideoPhase.UNKNOWN, "上次提交未取得任务标识，请核对服务商记录")
            return
        }
        if (phase == VideoPhase.DELETING) {
            try { works.remove(row.id); save(row, VideoPhase.DELETED) }
            catch (_: IOException) { retry(row, "清理文件失败") }
            return
        }
        if (phase == VideoPhase.DOWNLOADING && works.file(row.id).isFile) {
            publish(row, null)
            return
        }
        val snapshot = Json.parseToJsonElement(row.profile).jsonObject
        val record = (snapshot["profile"] ?: snapshot).jsonObject
        val profile = Json.decodeFromJsonElement<VideoProfile>(graphs?.restore(record) ?: record)
        val comfy = profile.protocol == VideoProtocol.COMFYUI
        val access = profiles.access(profile.id)
        if (access == null || (!comfy && access.apiKey.isBlank()) || access.profile.baseUrl != profile.baseUrl) {
            save(row, VideoPhase.PAUSED, "请恢复原视频配置的地址和密钥后继续")
            return
        }
        if (phase == VideoPhase.PENDING) {
            val posting = save(if (comfy) row.copy(remoteId = row.id) else row, VideoPhase.SUBMITTING, delay = 0)
            val id = try {
                if (comfy) gateway.createBound(profile, access.apiKey, row.prompt, snapshot.getValue("args").jsonObject, row.id)
                else gateway.create(profile, access.apiKey, row.prompt)
            }
            catch (cancel: CancellationException) { throw cancel }
            catch (e: Exception) {
                when {
                    e is VideoHttpFailure && e.status in setOf(401, 403) -> save(row, VideoPhase.PAUSED, e.detail.ifBlank { "请修复视频配置凭据（HTTP ${e.status}）" })
                    e is VideoHttpFailure && e.status in 400..499 && e.status != 408 -> save(row, VideoPhase.FAILED, e.detail.ifBlank { "服务商拒绝提交（HTTP ${e.status}）" })
                    comfy -> save(posting, VideoPhase.QUEUED, delay = 10000)
                    else -> save(row, VideoPhase.UNKNOWN, "提交结果待核实，请检查服务商记录")
                }
                return
            }
            save(row.copy(remoteId = id), VideoPhase.QUEUED, delay = 0)
            return
        }
        val remote = try { gateway.query(profile, access.apiKey, row.remoteId) }
        catch (cancel: CancellationException) { throw cancel }
        catch (e: Exception) {
            when {
                e is VideoHttpFailure && e.status in setOf(401, 403) -> save(row, VideoPhase.PAUSED, e.detail.ifBlank { "请修复视频配置凭据（HTTP ${e.status}）" })
                e is VideoHttpFailure && e.status == 404 -> save(row, VideoPhase.EXPIRED, "服务商已无法找到原任务")
                e is VideoHttpFailure && e.status in 400..499 && e.status !in setOf(408, 429) -> save(row, VideoPhase.FAILED, e.detail.ifBlank { "查询被拒绝（HTTP ${e.status}）" })
                else -> retry(row, "查询暂未成功")
            }
            return
        }
        when (remote.phase) {
            VideoPhase.DOWNLOADING -> {
                val saving = save(row, VideoPhase.DOWNLOADING, delay = 0)
                publish(saving, remote.download, profile, access.apiKey)
            }
            VideoPhase.QUEUED, VideoPhase.RUNNING -> save(row, remote.phase, delay = 10000)
            else -> save(row, remote.phase, remote.errorCode)
        }
    }

    private suspend fun publish(row: VideoRow, url: String?, profile: VideoProfile? = null, key: String = "") {
        val metadata = try {
            works.publish(row.id) { file ->
                if (profile?.protocol == VideoProtocol.COMFYUI) gateway.downloadFor(profile,key,requireNotNull(url),file)
                else gateway.download(requireNotNull(url),file)
            }
        } catch (cancel: CancellationException) { throw cancel }
        catch (_: Exception) {
            if (row.attempts >= 4) save(row, VideoPhase.PAUSED, "视频保存失败，请检查空间后继续")
            else retry(row, "视频保存失败，稍后重新查询")
            return
        }
        save(row.copy(durationMs = metadata.durationMs, width = metadata.width, height = metadata.height), VideoPhase.DONE)
    }

    private suspend fun retry(row: VideoRow, reason: String) {
        val wait = 5000L shl row.attempts.coerceAtMost(6)
        db.update(row.copy(detail = reason, nextAt = now() + wait, attempts = row.attempts + 1))
    }

    private suspend fun save(row: VideoRow, phase: VideoPhase, reason: String = "", delay: Long? = null): VideoRow =
        row.copy(phase = phase.name, detail = reason, updated = now(), nextAt = delay?.let { now() + it },
            attempts = if (phase.name == row.phase) row.attempts else 0).also { db.update(it) }

    private fun VideoRow.view() = VideoTask(id, owner, prompt, profileName, VideoPhase.valueOf(phase), detail, updated, durationMs, width, height)
}

package com.mine.mio.core.repository.generation

import com.mine.mio.core.domain.attachment.ImageBytes
import com.mine.mio.core.domain.generation.*
import com.mine.mio.core.domain.repository.*
import com.mine.mio.core.model.generation.*
import com.mine.mio.core.network.comfy.*
import java.io.File
import java.io.IOException
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.util.UUID
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.*

@Serializable private data class ImageRecord(val job: ImageJob, val profile: AdvancedImageProfile, val args: JsonObject,
    val source: ImageCreationSource, val remote: String = "", val next: Long = 0)

internal class ComfyImageJobsImpl(private val root: File, private val profiles: AdvancedImageProfileRepository,
    private val client: ComfyClient, private val media: MediaRepository) : ComfyImageJobs {
    private val gate = VideoMaintenance.lock
    private val journal = VideoMaintenance.imageRecords
    private val revision = MutableStateFlow(0L)
    private fun records() = root.listFiles { f -> f.extension == "json" }.orEmpty().map { Json.decodeFromString<ImageRecord>(it.readText()) }
    private fun read(id: String): ImageRecord? {
        val canonicalId = try {
            UUID.fromString(id).toString()
        } catch (_: IllegalArgumentException) {
            return null
        }
        return root.resolve("$canonicalId.json").takeIf(File::exists)
            ?.let { Json.decodeFromString(it.readText()) }
    }
    override val jobs = revision.map { journal.withLock { records() }.map(ImageRecord::job) }.flowOn(Dispatchers.IO)
    override suspend fun get(id: String,owner: String) = withContext(Dispatchers.IO) {
        journal.withLock { read(id) }?.job?.takeIf { it.owner == owner }
    }
    private suspend fun save(record: ImageRecord) = journal.withLock {
        root.mkdirs()
        val target = root.resolve(record.job.id+".json")
        val stage = root.resolve(record.job.id+".tmp")
        stage.outputStream().use { it.write(Json.encodeToString(record).toByteArray()); it.fd.sync() }
        Files.move(stage.toPath(),target.toPath(),StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
        pruneTerminalFiles()
        revision.update { it + 1 }
    }

    private fun pruneTerminalFiles() {
        val terminal = root.listFiles { f -> f.isFile && f.extension == "json" }.orEmpty()
            .mapNotNull { file ->
                val rec = runCatching { Json.decodeFromString<ImageRecord>(file.readText()) }.getOrNull()
                if (rec != null && rec.job.state in setOf("已保存", "失败")) file to file.lastModified() else null
            }
        if (terminal.size <= MAX_TERMINAL_FILES) return
        terminal.sortedBy { it.second }
            .take(terminal.size - MAX_TERMINAL_FILES)
            .forEach { (file, _) -> runCatching { file.delete() } }
    }
    override suspend fun submit(source: ImageCreationSource, args: JsonObject, owner: String, operation: String, offer: com.mine.mio.core.comfy.ComfyOffer?): ImageJob =
        withContext(Dispatchers.IO) { gate.withLock {
            val id = UUID.nameUUIDFromBytes(("$owner\u0000$operation").toByteArray()).toString()
            journal.withLock { read(id) }?.let { return@withLock it.job }
            val profile = requireNotNull(profiles.access(source.bindingId)).profile
            require(profile.baseUrl.isNotBlank()) { "请填写此图片配置的实例地址" }
            require(offer == null || (offer.profileId == profile.id && offer.baseUrl == profile.baseUrl && profile.protocol == AdvancedImageProtocol.COMFYUI)) { "图片实例已更换，请重新选择配置" }
            val graph = requireNotNull(offer?.graph ?: profile.workflow).forSubmission()
            graph.compile(args)
            val job = ImageJob(id,owner,"待提交")
            save(ImageRecord(job,profile.copy(workflow=graph),args,source.copy(operationId=id)))
            job
        } }
    override suspend fun resume(id: String,owner: String) = withContext(Dispatchers.IO) {
        gate.withLock {
            val r = journal.withLock { read(id) }
            if (r != null && r.job.owner == owner && r.job.state == "已暂停")
                save(r.copy(job=r.job.copy(state=if (r.remote.isBlank()) "待提交" else "生成中",detail=""),next=0))
        }
    }

    override suspend fun run(): Unit = withContext(Dispatchers.IO) {
        while (currentCoroutineContext().isActive) {
            val version = revision.value
            val pending = journal.withLock { records() }.filter { it.job.state in setOf("待提交","生成中") }.minByOrNull { it.next }
            if (pending == null) { revision.first { it != version }; continue }
            val wait = pending.next - System.currentTimeMillis()
            if (wait > 0) { withTimeoutOrNull(wait) { revision.first { it != version } }; continue }
            gate.withLock {
                journal.withLock { read(pending.job.id) }
                    ?.takeIf { it.job.state in setOf("待提交", "生成中") && it.next <= System.currentTimeMillis() }
                    ?.let { process(it) }
            }
        }
    }

    private suspend fun process(r: ImageRecord) {
        val profile = r.profile
        val flow = requireNotNull(profile.workflow)
        val access = profiles.access(profile.id)
        suspend fun update(state: String, detail: String = "", remote: String = r.remote, image: String? = null, delay: Long = 0) {
            save(r.copy(job=r.job.copy(state=state,detail=detail,image=image),remote=remote,next=System.currentTimeMillis()+delay))
        }
        if (access == null || access.profile.baseUrl != profile.baseUrl) {
            update("已暂停","请恢复原图片配置的地址后继续"); return
        }
        if (r.job.state == "待提交") {
            val id = r.job.id
            update("生成中",remote=id)
            try {
                val remote = client.submit(profile.baseUrl,access.apiKey,flow,r.args,id)
                update("生成中",remote=remote,delay=1200)
            } catch (cancel: CancellationException) { throw cancel }
            catch (e: VideoHttpFailure) {
                when {
                    e.status in setOf(401,403) -> update("已暂停","请检查图片配置凭据")
                    e.status in 400..499 && e.status!=408 -> update("失败",e.message.orEmpty())
                    else -> update("生成中","核对提交结果",id,delay=2000)
                }
            }
            catch (_: IOException) { update("生成中","核对提交结果",id,delay=2000) }
            catch (e: Exception) { update("失败",e.message.orEmpty()) }
            return
        }
        try {
            val status = client.status(profile.baseUrl,access.apiKey,r.remote,flow,false)
            when (status.phase) {
                ComfyPhase.MISSING -> update("已暂停","实例暂未找到任务，可继续查询")
                ComfyPhase.FAILED -> update("失败",status.detail)
                ComfyPhase.RUNNING, ComfyPhase.QUEUED -> update("生成中",delay=2500)
                ComfyPhase.READY -> {
                    val file = root.resolve(r.job.id+".part")
                    try {
                        client.download(profile.baseUrl,access.apiKey,requireNotNull(status.file),file)
                        val stored = media.publishCreation(ImageBytes { out -> file.inputStream().use { it.copyTo(out) } },r.source)
                        update("已保存",image=stored.reference)
                    } finally { file.delete() }
                }
            }
        } catch (cancel: CancellationException) { throw cancel }
        catch (e: VideoHttpFailure) {
            if (e.status in setOf(401,403)) update("已暂停","请检查实例凭据")
            else update("生成中","等待实例恢复",delay=10000)
        } catch (_: IOException) { update("生成中","等待网络恢复",delay=10000) }
        catch (e: Exception) { update("失败",e.message.orEmpty()) }
    }

    private companion object {
        const val MAX_TERMINAL_FILES = 200
    }
}

package com.mine.mio.core.remote

import com.mine.mio.core.domain.coroutines.runSuspendCatching

import com.mine.mio.core.domain.repository.AttachmentRepository
import com.mine.mio.core.domain.repository.ChatStreamRepository
import com.mine.mio.core.domain.repository.DataBackupException
import com.mine.mio.core.domain.repository.DataBackupRepository
import com.mine.mio.core.domain.repository.LinuxEnvRepository
import com.mine.mio.core.domain.repository.OrphanCategory
import com.mine.mio.core.domain.repository.OrphanCategoryReport
import com.mine.mio.core.domain.repository.OrphanCleanResult
import com.mine.mio.core.domain.repository.OrphanScanReport
import com.mine.mio.core.domain.repository.RemoteModelRepository
import com.mine.mio.core.domain.repository.StorageCleanerRepository
import com.mine.mio.core.model.ChatStreamEvent
import com.mine.mio.core.model.ChatStreamRequest
import com.mine.mio.core.model.DataBackupEstimate
import com.mine.mio.core.model.DataBackupInspection
import com.mine.mio.core.model.DataBackupProgress
import com.mine.mio.core.model.DataBackupResult
import com.mine.mio.core.model.LinuxEnvStatus
import com.mine.mio.core.model.ModelInfo
import com.mine.mio.core.model.Provider
import com.mine.mio.core.model.RootfsImageInfo
import com.mine.mio.core.model.log.MineLog
import com.mine.mio.core.server.api.BoolResponseDto
import com.mine.mio.core.server.api.InvalidateScopes
import com.mine.mio.core.server.api.LinuxEnvActionRequestDto
import com.mine.mio.core.server.api.LinuxEnvActionResponseDto
import com.mine.mio.core.server.api.LinuxEnvSnapshotDto
import com.mine.mio.core.server.api.OrphanCleanRequestDto
import com.mine.mio.core.server.api.OrphanCleanResultDto
import com.mine.mio.core.server.api.OrphanScanReportDto
import com.mine.mio.core.server.api.ProviderTestRequestDto
import com.mine.mio.core.server.api.ProviderTestResponseDto
import com.mine.mio.core.server.api.RemoteModelsRequestDto
import com.mine.mio.core.server.api.SweepOrphansRequestDto
import com.mine.mio.core.server.api.SweepOrphansResponseDto
import java.io.InputStream
import java.io.OutputStream
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicReference
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking

internal class RemoteRemoteModelRepository(
    private val client: RemoteHttpClient,
) : RemoteModelRepository {
    override suspend fun listModels(provider: Provider, forceRefresh: Boolean): List<ModelInfo> =
        client.post("/providers/remote-models", RemoteModelsRequestDto(provider, forceRefresh))
}

internal class RemoteChatStreamRepository(
    private val client: RemoteHttpClient,
) : ChatStreamRepository {
    override fun stream(request: ChatStreamRequest): Flow<ChatStreamEvent> = flow {
        val prompt = request.messages.lastOrNull()?.texts?.joinToString("\n").orEmpty().ifBlank { "ping" }
        val resp: ProviderTestResponseDto = try {
            client.post(
                "/providers/test-connection",
                ProviderTestRequestDto(
                    provider = request.provider,
                    modelId = request.modelId,
                    prompt = prompt,
                    maxTokens = request.maxTokens ?: 16,
                ),
            )
        } catch (e: CancellationException) {
            throw e
        } catch (e: Throwable) {
            emit(ChatStreamEvent.Failed(e.message ?: "远端连接测试失败"))
            return@flow
        }
        if (resp.ok) {
            if (resp.text.isNotEmpty()) emit(ChatStreamEvent.TextDelta(resp.text))
            emit(ChatStreamEvent.Done())
        } else {
            emit(ChatStreamEvent.Failed(resp.error ?: "连接失败"))
        }
    }
}

internal class RemoteLinuxEnvRepository(
    private val client: RemoteHttpClient,
    private val stream: ServerEventStream,
    private val scope: CoroutineScope,
) : LinuxEnvRepository {
    private val latestSnapshot = AtomicReference(LinuxEnvSnapshotDto())
    private val containerPaths = ConcurrentHashMap<String, String>()
    @Volatile
    private var unsupported: Boolean = false

    internal val snapshotFlow: RemoteCachedFlow<LinuxEnvSnapshotDto> =
        remoteObservedFlow(stream, InvalidateScopes.LINUX_ENV) {
            val snap: LinuxEnvSnapshotDto = try {
                client.get<LinuxEnvSnapshotDto>("/linux-env").also { unsupported = false }
            } catch (e: RemoteApiException) {
                if (e.statusCode == 501) {
                    unsupported = true
                    LinuxEnvSnapshotDto()
                } else {
                    throw e
                }
            }
            latestSnapshot.set(snap)
            snap
        }

    override val defaultContainerUrl: String
        get() = latestSnapshot.get().defaultContainerUrl

    override val status: Flow<Map<String, LinuxEnvStatus>> =
        snapshotFlow.map { it.statuses }

    override val installFailures: Flow<Map<String, String>> =
        snapshotFlow.map { it.installFailures }

    override suspend fun install(envId: String, url: String): String? {
        containerPaths.remove(envId)
        return client.post<LinuxEnvActionRequestDto, LinuxEnvActionResponseDto>(
            "/linux-env/${enc(envId)}/install",
            LinuxEnvActionRequestDto(url),
        ).error.also { snapshotFlow.refreshNow() }
    }

    override fun startInstall(envId: String, url: String): Boolean {
        containerPaths.remove(envId)
        return runBlocking(Dispatchers.IO) {
            runSuspendCatching {
                client.post<LinuxEnvActionRequestDto, LinuxEnvActionResponseDto>(
                    "/linux-env/${enc(envId)}/start-install",
                    LinuxEnvActionRequestDto(url),
                ).accepted
            }.getOrDefault(false)
        }.also { accepted ->
            if (accepted) scope.launch { snapshotFlow.refreshNow() }
        }
    }

    override fun clearInstallFailure(envId: String) {
        scope.launch {
            runSuspendCatching { client.delete<BoolResponseDto>("/linux-env/${enc(envId)}/failure") }
            snapshotFlow.refreshNow()
        }
    }

    override suspend fun reinstall(envId: String, url: String): String? {
        containerPaths.remove(envId)
        return client.post<LinuxEnvActionRequestDto, LinuxEnvActionResponseDto>(
            "/linux-env/${enc(envId)}/reinstall",
            LinuxEnvActionRequestDto(url),
        ).error.also { snapshotFlow.refreshNow() }
    }

    override suspend fun uninstall(envId: String): String? {
        containerPaths.remove(envId)
        return client.delete<LinuxEnvActionResponseDto>("/linux-env/${enc(envId)}").error
            .also { snapshotFlow.refreshNow() }
    }

    override suspend fun imageInfo(envId: String): RootfsImageInfo? {
        if (unsupported) return null
        return try {
            client.get<LinuxEnvActionResponseDto>("/linux-env/${enc(envId)}/image").imageInfo
        } catch (e: RemoteApiException) {
            if (e.statusCode == 501) {
                unsupported = true
                null
            } else {
                throw e
            }
        }
    }

    override fun statusOf(envId: String): LinuxEnvStatus =
        latestSnapshot.get().statuses[envId] ?: LinuxEnvStatus.NotInstalled

    override fun containerPath(envId: String): String {
        if (unsupported) return ""
        return containerPaths[envId] ?: runBlocking(Dispatchers.IO) {
            try {
                client.get<LinuxEnvActionResponseDto>("/linux-env/${enc(envId)}/path").path
            } catch (e: RemoteApiException) {
                if (e.statusCode == 501) unsupported = true
                ""
            } catch (ce: CancellationException) {
                throw ce
            } catch (err: Throwable) {
                MineLog.w("RemoteLinuxEnv", "获取容器路径失败 (envId=$envId): ${err.message}")
                ""
            }.also { if (it.isNotEmpty()) containerPaths[envId] = it }
        }
    }
}

internal class RemoteDataBackupRepository(
    private val client: RemoteHttpClient,
    private val scope: CoroutineScope,
) : DataBackupRepository {

    override suspend fun estimate(): DataBackupEstimate =
        client.get("/backup/estimate")

    override suspend fun inspect(input: InputStream): DataBackupInspection = try {
        client.postStreamForJson("/backup/inspect", input)
    } catch (e: RemoteApiException) {
        throw DataBackupException(e.message, e)
    }

    override suspend fun exportTo(
        output: OutputStream,
        onProgress: (DataBackupProgress) -> Unit,
    ): DataBackupResult = try {
        onProgress(DataBackupProgress.Preparing)
        val bytes = client.postForStream(
            path = "/backup/export",
            output = output,
            onBytesRead = { done, total ->
                onProgress(DataBackupProgress.Packing(done, if (total > 0L) total else done))
            },
        )
        DataBackupResult.Exported(bytes)
    } catch (e: CancellationException) {
        throw e
    } catch (e: RemoteApiException) {
        throw DataBackupException(e.message, e)
    }

    override suspend fun importFrom(
        input: InputStream,
        onProgress: (DataBackupProgress) -> Unit,
    ): DataBackupResult = try {
        onProgress(DataBackupProgress.Preparing)
        client.postStreamForJson(
            path = "/backup/import",
            input = input,
            onBytesWritten = { done -> onProgress(DataBackupProgress.Packing(done, done)) },
        )
    } catch (e: CancellationException) {
        throw e
    } catch (e: RemoteApiException) {
        throw DataBackupException(e.message, e)
    }

    override fun cancel() {
        scope.launch {
            runSuspendCatching { client.postEmpty<BoolResponseDto>("/backup/cancel") }
        }
    }
}

internal class RemoteStorageCleanerRepository(
    private val client: RemoteHttpClient,
) : StorageCleanerRepository {
    override suspend fun scanOrphans(): OrphanScanReport {
        val dto: OrphanScanReportDto = client.get("/storage/cleaner/scan")
        return OrphanScanReport(
            categories = dto.categories.mapNotNull { item ->
                val category = OrphanCategory.entries.firstOrNull { it.name == item.category } ?: return@mapNotNull null
                OrphanCategoryReport(category, item.itemCount, item.bytes)
            },
            scannedAt = dto.scannedAt,
        )
    }

    override suspend fun cleanOrphans(categories: Set<OrphanCategory>): OrphanCleanResult {
        val dto: OrphanCleanResultDto = client.post(
            "/storage/cleaner/clean",
            OrphanCleanRequestDto(categories.map { it.name }),
        )
        return OrphanCleanResult(dto.deletedItems, dto.freedBytes)
    }
}

internal class RemoteAttachmentRepository(
    private val client: RemoteHttpClient,
) : AttachmentRepository {
    override suspend fun retainExistingImages() {
        client.postEmpty<BoolResponseDto>("/attachments/retain")
    }

    override suspend fun sweepOrphans(keepYoungerThanMs: Long): Int =
        client.post<SweepOrphansRequestDto, SweepOrphansResponseDto>(
            "/attachments/sweep",
            SweepOrphansRequestDto(keepYoungerThanMs),
        ).deleted

    override suspend fun storeDocument(fileName: String, input: InputStream): com.mine.mio.core.model.StoredDocument? =
        client.postStreamForJson("/attachments/documents/upload?name=${enc(fileName)}", input)

    override suspend fun listDocuments(): List<com.mine.mio.core.model.StoredDocument> =
        client.get("/attachments/documents")
}

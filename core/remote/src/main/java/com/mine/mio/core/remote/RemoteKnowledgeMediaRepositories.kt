package com.mine.mio.core.remote

import com.mine.mio.core.domain.coroutines.runSuspendCatching

import com.mine.mio.core.domain.attachment.ImageBytes
import com.mine.mio.core.domain.repository.GalleryImageStorage
import com.mine.mio.core.domain.repository.KnowledgeBaseRepository
import com.mine.mio.core.domain.repository.KnowledgeDocumentSource
import com.mine.mio.core.domain.repository.KnowledgeIndexRepository
import com.mine.mio.core.domain.repository.MediaImageEntry
import com.mine.mio.core.domain.repository.MediaImageInfo
import com.mine.mio.core.domain.repository.MediaImageSize
import com.mine.mio.core.domain.repository.MediaLink
import com.mine.mio.core.domain.repository.MediaRepository
import com.mine.mio.core.domain.repository.MediaSettings
import com.mine.mio.core.domain.repository.MemoryRepository
import com.mine.mio.core.domain.repository.StoredMediaImage
import com.mine.mio.core.model.KnowledgeBase
import com.mine.mio.core.model.KnowledgeDocument
import com.mine.mio.core.model.KnowledgeSearchResult
import com.mine.mio.core.model.MemoryCategory
import com.mine.mio.core.model.MemoryFile
import com.mine.mio.core.model.MemoryScope
import com.mine.mio.core.model.MemoryWriteResult
import com.mine.mio.core.model.Provider
import com.mine.mio.core.model.generation.ImageCreationSource
import com.mine.mio.core.server.api.BoolResponseDto
import com.mine.mio.core.server.api.CloudOutputDto
import com.mine.mio.core.server.api.ConnectR2Dto
import com.mine.mio.core.server.api.GalleryImageStorageDto
import com.mine.mio.core.server.api.IdListDto
import com.mine.mio.core.server.api.IntValueDto
import com.mine.mio.core.server.api.InvalidateScopes
import com.mine.mio.core.server.api.KnowledgeDocSourceDto
import com.mine.mio.core.server.api.KnowledgeSearchQueryDto
import com.mine.mio.core.server.api.KnowledgeUploadDto
import com.mine.mio.core.server.api.MediaImageEntryDto
import com.mine.mio.core.server.api.MediaImageInfoDto
import com.mine.mio.core.server.api.MediaPublishCreationDto
import com.mine.mio.core.server.api.MediaSettingsDto
import com.mine.mio.core.server.api.MediaUploadDto
import com.mine.mio.core.server.api.MediaUploadResponseDto
import com.mine.mio.core.server.api.MemoryAppendDto
import com.mine.mio.core.server.api.MemoryDeleteDto
import com.mine.mio.core.server.api.MemoryFieldsDto
import com.mine.mio.core.server.api.MemoryPinDto
import com.mine.mio.core.server.api.MemoryReorderDto
import com.mine.mio.core.server.api.MemoryReplaceDto
import com.mine.mio.core.server.api.MemoryWriteDto
import com.mine.mio.core.server.api.NameDto
import com.mine.mio.core.server.api.SignedMediaUrlDto
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.OutputStream
import java.security.MessageDigest
import java.time.Instant
import java.util.Base64
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.launch

internal class RemoteKnowledgeBaseRepository(
    private val client: RemoteHttpClient,
    private val stream: ServerEventStream,
    diskSlot: SwrDiskSlot<List<KnowledgeBase>>? = null,
) : KnowledgeBaseRepository {
    private val knowledgeBasesFlow =
        remoteObservedFlow(stream, InvalidateScopes.KNOWLEDGE, diskSlot = diskSlot) {
            client.get<List<KnowledgeBase>>("/knowledge/bases")
        }
    override val knowledgeBases: Flow<List<KnowledgeBase>> = knowledgeBasesFlow
    override suspend fun getById(id: String): KnowledgeBase? = client.getOrNull("/knowledge/bases/${enc(id)}")
    override suspend fun upsert(knowledgeBase: KnowledgeBase) {
        client.put<KnowledgeBase, KnowledgeBase>("/knowledge/bases/${enc(knowledgeBase.id)}", knowledgeBase)
        knowledgeBasesFlow.refreshNow()
    }
    override suspend fun delete(id: String) {
        client.delete<BoolResponseDto>("/knowledge/bases/${enc(id)}")
        knowledgeBasesFlow.refreshNow()
    }
}

internal class RemoteKnowledgeIndexRepository(
    private val client: RemoteHttpClient,
    private val stream: ServerEventStream,
    private val flowRegistry: RemoteFlowRegistry = RemoteFlowRegistry(stream),
) : KnowledgeIndexRepository {
    override fun documents(kbId: String): Flow<List<KnowledgeDocument>> =
        flowRegistry.getOrCreate("kb:docs:$kbId", InvalidateScopes.KNOWLEDGE) {
            client.get("/knowledge/bases/${enc(kbId)}/documents")
        }
    override suspend fun readDocumentSource(docId: String): KnowledgeDocumentSource? =
        client.getOrNull<KnowledgeDocSourceDto>("/knowledge/documents/${enc(docId)}/source")
            ?.let { KnowledgeDocumentSource(it.name, it.text) }
    override suspend fun renameDocument(docId: String, name: String) {
        client.patch<NameDto, BoolResponseDto>("/knowledge/documents/${enc(docId)}/name", NameDto(name))
        flowRegistry.refreshByScope(InvalidateScopes.KNOWLEDGE)
    }
    override suspend fun importFile(kbId: String, fileName: String, mime: String, bytes: ByteArray) {
        client.post<KnowledgeUploadDto, BoolResponseDto>(
            "/knowledge/bases/${enc(kbId)}/documents",
            KnowledgeUploadDto(fileName, mime, Base64.getEncoder().encodeToString(bytes)),
        )
        flowRegistry.refreshByScope(InvalidateScopes.KNOWLEDGE)
    }
    override suspend fun retryDocument(docId: String) {
        client.postEmpty<BoolResponseDto>("/knowledge/documents/${enc(docId)}/retry")
        flowRegistry.refreshByScope(InvalidateScopes.KNOWLEDGE)
    }
    override suspend fun deleteDocument(docId: String) {
        client.delete<BoolResponseDto>("/knowledge/documents/${enc(docId)}")
        flowRegistry.refreshByScope(InvalidateScopes.KNOWLEDGE)
    }
    override suspend fun search(kbId: String, query: String): KnowledgeSearchResult =
        client.post("/knowledge/bases/${enc(kbId)}/search", KnowledgeSearchQueryDto(query))
    override suspend fun rebuild(kbId: String) {
        client.postEmpty<BoolResponseDto>("/knowledge/bases/${enc(kbId)}/rebuild")
        flowRegistry.refreshByScope(InvalidateScopes.KNOWLEDGE)
    }
    override suspend fun staleCount(kbId: String): Int =
        client.get<IntValueDto>("/knowledge/bases/${enc(kbId)}/stale-count").value
}

internal class RemoteMemoryRepository(
    private val client: RemoteHttpClient,
    private val stream: ServerEventStream,
    private val flowRegistry: RemoteFlowRegistry = RemoteFlowRegistry(stream),
) : MemoryRepository {
    override fun filesFlow(scope: MemoryScope): Flow<List<MemoryFile>> =
        flowRegistry.getOrCreate("memory:files:${scope.type.name}:${scope.id}", InvalidateScopes.MEMORY) {
            getFiles(scope)
        }
    override suspend fun getFiles(scope: MemoryScope): List<MemoryFile> =
        client.get("/memory/files?scopeType=${scope.type.name}&scopeId=${enc(scope.id)}")
    override suspend fun getFile(scope: MemoryScope, category: MemoryCategory, name: String): MemoryFile? =
        client.getOrNull(
            "/memory/file?scopeType=${scope.type.name}&scopeId=${enc(scope.id)}&category=${category.name}&name=${enc(name)}",
        )
    override suspend fun writeFile(scope: MemoryScope, category: MemoryCategory, name: String, content: String, ifVersion: String?): MemoryWriteResult =
        client.post<MemoryWriteDto, MemoryWriteResult>("/memory/write", MemoryWriteDto(scope, category, name, content, ifVersion))
            .also { flowRegistry.refreshByScope(InvalidateScopes.MEMORY) }
    override suspend fun replaceInFile(scope: MemoryScope, category: MemoryCategory, name: String, oldStr: String, newStr: String, ifVersion: String?): MemoryWriteResult =
        client.post<MemoryReplaceDto, MemoryWriteResult>("/memory/replace", MemoryReplaceDto(scope, category, name, oldStr, newStr, ifVersion))
            .also { flowRegistry.refreshByScope(InvalidateScopes.MEMORY) }
    override suspend fun appendToFile(scope: MemoryScope, category: MemoryCategory, name: String, line: String, ifVersion: String?): MemoryWriteResult =
        client.post<MemoryAppendDto, MemoryWriteResult>("/memory/append", MemoryAppendDto(scope, category, name, line, ifVersion))
            .also { flowRegistry.refreshByScope(InvalidateScopes.MEMORY) }
    override suspend fun deleteFile(scope: MemoryScope, category: MemoryCategory, name: String, ifVersion: String?): MemoryWriteResult =
        client.post<MemoryDeleteDto, MemoryWriteResult>("/memory/delete", MemoryDeleteDto(scope, category, name, ifVersion))
            .also { flowRegistry.refreshByScope(InvalidateScopes.MEMORY) }
    override suspend fun updateFileFields(scope: MemoryScope, category: MemoryCategory, name: String, newName: String, description: String, aliases: List<String>, body: String): MemoryWriteResult =
        client.post<MemoryFieldsDto, MemoryWriteResult>("/memory/fields", MemoryFieldsDto(scope, category, name, newName, description, aliases, body))
            .also { flowRegistry.refreshByScope(InvalidateScopes.MEMORY) }
    override suspend fun deleteScopeFiles(scope: MemoryScope) {
        client.post<MemoryScope, BoolResponseDto>("/memory/delete-scope", scope)
        flowRegistry.refreshByScope(InvalidateScopes.MEMORY)
    }
    override suspend fun setPinned(scope: MemoryScope, category: MemoryCategory, name: String, pinned: Boolean) {
        client.post<MemoryPinDto, BoolResponseDto>("/memory/pin", MemoryPinDto(scope, category, name, pinned))
        flowRegistry.refreshByScope(InvalidateScopes.MEMORY)
    }
    override suspend fun reorder(scope: MemoryScope, category: MemoryCategory, orderedNames: List<String>) {
        client.post<MemoryReorderDto, BoolResponseDto>("/memory/reorder", MemoryReorderDto(scope, category, orderedNames))
        flowRegistry.refreshByScope(InvalidateScopes.MEMORY)
    }
    override suspend fun listNonGlobalScopes(): List<MemoryScope> = client.get("/memory/non-global-scopes")
}

internal class RemoteMediaRepository(
    private val client: RemoteHttpClient,
    private val stream: ServerEventStream,
    private val cacheDir: File,
    scope: CoroutineScope,
) : MediaRepository {
    private val _settings = MutableStateFlow(MediaSettings())
    override val settings: StateFlow<MediaSettings> = _settings.asStateFlow()

    init {
        scope.launch {
            remoteObservedFlow(stream, InvalidateScopes.MEDIA) {
                client.get<MediaSettingsDto>("/media/settings").toDomain()
            }.collect { fetched ->
                _settings.value = fetched
            }
        }
    }

    override suspend fun connectR2(endpoint: String, bucket: String, accessKey: String, secret: String) {
        val updated = client.put<ConnectR2Dto, MediaSettingsDto>(
            "/media/settings/r2",
            ConnectR2Dto(endpoint, bucket, accessKey, secret),
        )
        _settings.value = updated.toDomain()
    }

    override suspend fun testConnection() {
        client.postEmpty<BoolResponseDto>("/media/settings/test")
    }

    override suspend fun setCloudOutput(enabled: Boolean) {
        val updated = client.patch<CloudOutputDto, MediaSettingsDto>(
            "/media/settings/cloud-output",
            CloudOutputDto(enabled),
        )
        _settings.value = updated.toDomain()
    }

    override suspend fun usesImageUrls(provider: Provider, modelKey: String, wireId: String): Boolean = false
    override suspend fun setImageUrls(provider: Provider, modelKey: String, wireId: String, enabled: Boolean) = Unit
    override suspend fun outboundImageUrl(reference: String): String = previewUrl(reference)

    override suspend fun storeGeneratedImage(image: ImageBytes, description: String): StoredMediaImage {
        val ref = importImage(image, "generated.png")
        return StoredMediaImage(ref, saveLocal(ref))
    }

    override suspend fun publishCreation(image: ImageBytes, source: ImageCreationSource): StoredMediaImage {
        val out = ByteArrayOutputStream()
        image.writeTo(out)
        val raw = out.toByteArray()
        val b64 = Base64.getEncoder().encodeToString(raw)
        val resp = client.post<MediaPublishCreationDto, MediaUploadResponseDto>(
            "/media/creations",
            MediaPublishCreationDto(base64 = b64, mime = "image/png", source = source),
        )
        val cached = cacheLocalBytes(resp.reference, raw)
        refreshMediaLists()
        return StoredMediaImage(resp.reference, cached ?: saveLocal(resp.reference))
    }

    private fun cacheLocalBytes(reference: String, raw: ByteArray): File? = runCatching {
        val target = cachedFileFor(reference)
        target.parentFile?.mkdirs()
        val tmp = File(target.parentFile, "${target.name}.tmp")
        tmp.writeBytes(raw)
        if (target.exists()) target.delete()
        if (!tmp.renameTo(target)) tmp.delete()
        target.takeIf { it.isFile }
    }.getOrNull()

    private fun MediaSettingsDto.toDomain() = MediaSettings(
        cloudOutput = cloudOutput,
        r2Endpoint = r2Endpoint,
        r2Bucket = r2Bucket,
    )

    override suspend fun importImage(image: ImageBytes, name: String): String {
        val out = ByteArrayOutputStream()
        image.writeTo(out)
        val raw = out.toByteArray()
        val b64 = Base64.getEncoder().encodeToString(raw)
        val mime = inferImageMime(name)
        val resp = client.post<MediaUploadDto, MediaUploadResponseDto>("/media/upload", MediaUploadDto(name, mime, b64))
        // 上传成功后顺手落入当前节点本地缓存，发送后的消息气泡直接 0ms 命中，免二次从 Server 下载
        runCatching {
            val target = cachedFileFor(resp.reference)
            target.parentFile?.mkdirs()
            val tmp = File(target.parentFile, "${target.name}.tmp")
            tmp.writeBytes(raw)
            if (target.exists()) target.delete()
            if (!tmp.renameTo(target)) tmp.delete()
        }
        refreshMediaLists()
        return resp.reference
    }

    private fun inferImageMime(name: String): String = when (name.substringAfterLast('.', "").lowercase()) {
        "jpg", "jpeg" -> "image/jpeg"
        "webp" -> "image/webp"
        "gif" -> "image/gif"
        "heic", "heif" -> "image/heic"
        else -> "image/png"
    }

    override suspend fun deleteImages(references: Set<String>): Int =
        client.post<IdListDto, IntValueDto>("/media/images/delete", IdListDto(references.toList())).value
            .also { refreshMediaLists() }

    private val imagesFlow: RemoteCachedFlow<List<MediaImageEntry>> = remoteObservedFlow(stream, InvalidateScopes.MEDIA) {
        client.get<List<MediaImageEntryDto>>("/media/images").map {
            MediaImageEntry(it.reference, it.time, MediaImageSize.from(it.width, it.height), it.creation)
        }
    }

    private val imageStorageFlow: RemoteCachedFlow<GalleryImageStorage> = remoteObservedFlow(stream, InvalidateScopes.MEDIA) {
        val dto = client.get<GalleryImageStorageDto>("/media/images/storage")
        GalleryImageStorage(dto.count, dto.localBytes)
    }

    private suspend fun refreshMediaLists() {
        imagesFlow.refreshNow()
        imageStorageFlow.refreshNow()
    }

    override fun images(): Flow<List<MediaImageEntry>> = imagesFlow

    override suspend fun imageInfo(reference: String): MediaImageInfo {
        val dto = client.get<MediaImageInfoDto>("/media/images/info?ref=${enc(reference)}")
        return MediaImageInfo(
            title = dto.title,
            localFile = cachedFileFor(reference).takeIf { it.isFile },
            sha256 = dto.sha256,
            mime = dto.mime,
            sizeBytes = dto.sizeBytes,
            width = dto.width,
            height = dto.height,
            time = dto.time,
            description = dto.description,
            hasCloudObject = dto.hasCloudObject,
            sourceUrl = dto.sourceUrl,
            deleted = dto.deleted,
            originalFileName = dto.originalFileName,
        )
    }

    override fun imageLink(reference: String): Flow<MediaLink?> = flow {
        emit(runSuspendCatching { refreshImageLink(reference) }.getOrNull())
    }

    override suspend fun refreshImageLink(reference: String): MediaLink {
        val signed = client.get<SignedMediaUrlDto>("/media/sign?ref=${enc(reference)}")
        return MediaLink("${client.baseUrl}${signed.path}", Instant.ofEpochSecond(signed.expiresAtEpochSec))
    }

    override suspend fun previewUrl(reference: String): String = client.signedMediaUrl(reference)

    override suspend fun localCopy(reference: String): File? {
        val target = cachedFileFor(reference)
        if (target.isFile && target.length() > 0L) return target
        val bytes = client.getBytesOrNull("/media/content?ref=${enc(reference)}") ?: return null
        target.parentFile?.mkdirs()
        val tmp = File(target.parentFile, "${target.name}.${System.nanoTime()}.tmp")
        try {
            tmp.writeBytes(bytes)
            if (!tmp.renameTo(target)) {
                tmp.copyTo(target, overwrite = true)
                tmp.delete()
            }
        } catch (t: Throwable) {
            tmp.delete()
            throw t
        }
        return target
    }

    override suspend fun saveLocal(reference: String): File =
        localCopy(reference) ?: throw IllegalStateException("Remote media '$reference' unavailable")

    override suspend fun restoreOriginal(reference: String, image: ImageBytes): File {
        val ref = importImage(image, "restored.png")
        return saveLocal(ref)
    }

    override fun observeImageStorage(): Flow<GalleryImageStorage> = imageStorageFlow

    override suspend fun exportBase64(reference: String, destination: OutputStream) {
        val bytes = client.getBytesOrNull("/media/content?ref=${enc(reference)}")
            ?: throw IllegalStateException("Remote media '$reference' unavailable")
        destination.write(Base64.getEncoder().encode(bytes))
    }

    private fun cachedFileFor(reference: String): File {
        val hash = MessageDigest.getInstance("SHA-256")
            .digest(reference.toByteArray(Charsets.UTF_8))
            .joinToString("") { "%02x".format(it) }
            .take(24)
        return File(cacheDir, "$hash.bin")
    }
}

package com.mine.mio.core.remote

import com.mine.mio.core.comfy.ComfyOffer
import com.mine.mio.core.comfy.ComfyWorkflow
import com.mine.mio.core.domain.attachment.ImageBytes
import com.mine.mio.core.domain.generation.ComfyDefinitions
import com.mine.mio.core.domain.generation.ComfyImageJobs
import com.mine.mio.core.domain.generation.ComfyProfileTest
import com.mine.mio.core.domain.generation.ImageJob
import com.mine.mio.core.domain.generation.VideoGenerationService
import com.mine.mio.core.domain.generation.VideoPhase
import com.mine.mio.core.domain.generation.VideoTask
import com.mine.mio.core.domain.repository.AdvancedImageAccess
import com.mine.mio.core.domain.repository.AdvancedImageGenerationRepository
import com.mine.mio.core.domain.repository.AdvancedImageProfileRepository
import com.mine.mio.core.domain.repository.AsrRepository
import com.mine.mio.core.domain.repository.GeminiVoice
import com.mine.mio.core.domain.repository.GeminiVoicesRepository
import com.mine.mio.core.domain.repository.ImageGenerationRepository
import com.mine.mio.core.domain.repository.TtsRepository
import com.mine.mio.core.domain.repository.VideoAccess
import com.mine.mio.core.domain.repository.VideoProfileRepository
import com.mine.mio.core.domain.repository.VoiceCreationUnconfirmed
import com.mine.mio.core.domain.repository.VoiceProfilesRepository
import com.mine.mio.core.model.Provider
import com.mine.mio.core.model.VoiceProfile
import com.mine.mio.core.model.VoiceProtocol
import com.mine.mio.core.model.generation.AdvancedImageProfile
import com.mine.mio.core.model.generation.ImageCreationSource
import com.mine.mio.core.model.generation.VideoProfile
import com.mine.mio.core.server.api.AdvancedImageAccessDto
import com.mine.mio.core.server.api.AdvancedImageGenRequestDto
import com.mine.mio.core.server.api.AsrTranscribeRequestDto
import com.mine.mio.core.server.api.BoolResponseDto
import com.mine.mio.core.server.api.ComfyDefinitionsRequestDto
import com.mine.mio.core.server.api.ComfyImageJobDto
import com.mine.mio.core.server.api.ComfyImageJobSubmitDto
import com.mine.mio.core.server.api.ComfyProfileTestRequestDto
import com.mine.mio.core.server.api.GeminiVoiceDto
import com.mine.mio.core.server.api.GeminiVoiceReplicateRequestDto
import com.mine.mio.core.server.api.GeminiVoicesListRequestDto
import com.mine.mio.core.server.api.InvalidateScopes
import com.mine.mio.core.server.api.SimpleImageGenRequestDto
import com.mine.mio.core.server.api.StringValueDto
import com.mine.mio.core.server.api.TtsSynthesizeRequestDto
import com.mine.mio.core.server.api.VideoAccessDto
import com.mine.mio.core.server.api.VideoSubmitDto
import com.mine.mio.core.server.api.VideoTaskDto
import java.io.File
import java.util.Base64
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonObject

internal class RemoteVoiceProfilesRepository(
    private val client: RemoteHttpClient,
    private val stream: ServerEventStream,
    diskSlot: SwrDiskSlot<List<VoiceProfile>>? = null,
) : VoiceProfilesRepository {
    internal val profilesFlow: RemoteCachedFlow<List<VoiceProfile>> =
        remoteObservedFlow(stream, InvalidateScopes.VOICE, diskSlot = diskSlot) { client.get("/voice/profiles") }

    override val profiles: Flow<List<VoiceProfile>> = profilesFlow

    override suspend fun save(profiles: List<VoiceProfile>) {
        client.put<List<VoiceProfile>, BoolResponseDto>("/voice/profiles", profiles)
        profilesFlow.refreshNow()
    }
}

internal class RemoteAsrRepository(
    private val client: RemoteHttpClient,
) : AsrRepository {
    override suspend fun transcribe(
        provider: Provider,
        modelName: String,
        audio: ByteArray,
        fileName: String,
        language: String,
        prompt: String,
        protocol: VoiceProtocol,
    ): String {
        val dto = AsrTranscribeRequestDto(
            provider = provider,
            modelName = modelName,
            audioBase64 = Base64.getEncoder().encodeToString(audio),
            fileName = fileName,
            language = language,
            prompt = prompt,
            protocol = protocol,
        )
        return client.post<AsrTranscribeRequestDto, StringValueDto>("/voice/asr/transcribe", dto).value.orEmpty()
    }
}

internal class RemoteTtsRepository(
    private val client: RemoteHttpClient,
) : TtsRepository {
    override suspend fun synthesize(
        provider: Provider,
        modelName: String,
        voice: String,
        text: String,
        responseFormat: String,
        protocol: VoiceProtocol,
        instruction: String,
    ): ByteArray = client.postJsonForBytes(
        "/voice/tts/synthesize",
        TtsSynthesizeRequestDto(provider, modelName, voice, text, responseFormat, protocol, instruction),
    )

    override fun streamPcm(
        provider: Provider,
        modelName: String,
        voice: String,
        text: String,
        protocol: VoiceProtocol,
        instruction: String,
    ): Flow<ByteArray> = flow {
        // 16-bit mono PCM 每采样帧占 2 字节；HTTP 分块可能截出奇数长度，这里做 1 字节余数拼接对齐，避免播放器崩溃。
        var carry: Byte? = null
        client.postJsonForChunkFlow(
            "/voice/tts/stream-pcm",
            TtsSynthesizeRequestDto(provider, modelName, voice, text, "pcm", protocol, instruction),
        ).collect { raw ->
            if (raw.isEmpty()) return@collect
            val combined = if (carry != null) {
                ByteArray(raw.size + 1).also { out ->
                    out[0] = carry!!
                    raw.copyInto(out, destinationOffset = 1)
                }
            } else {
                raw
            }
            if (combined.size % 2 == 1) {
                carry = combined[combined.lastIndex]
                if (combined.size > 1) {
                    emit(combined.copyOf(combined.size - 1))
                }
            } else {
                carry = null
                emit(combined)
            }
        }
    }
}

internal class RemoteGeminiVoicesRepository(
    private val client: RemoteHttpClient,
) : GeminiVoicesRepository {
    override suspend fun list(profile: VoiceProfile): List<GeminiVoice> =
        client.post<GeminiVoicesListRequestDto, List<GeminiVoiceDto>>(
            "/voice/gemini/list",
            GeminiVoicesListRequestDto(profile),
        ).map { GeminiVoice(it.id, it.displayName, it.type) }

    override suspend fun replicate(
        profile: VoiceProfile,
        name: String,
        sample: ByteArray,
        consent: ByteArray,
    ): GeminiVoice {
        val enc = Base64.getEncoder()
        return try {
            val dto: GeminiVoiceDto = client.post(
                "/voice/gemini/replicate",
                GeminiVoiceReplicateRequestDto(
                    profile = profile,
                    name = name,
                    sampleBase64 = enc.encodeToString(sample),
                    consentBase64 = enc.encodeToString(consent),
                ),
            )
            GeminiVoice(dto.id, dto.displayName, dto.type)
        } catch (e: RemoteApiException) {
            if (e.code == "VOICE_UNCONFIRMED") throw VoiceCreationUnconfirmed()
            throw e
        }
    }
}

internal class RemoteAdvancedImageProfileRepository(
    private val client: RemoteHttpClient,
    private val stream: ServerEventStream,
    diskSlot: SwrDiskSlot<List<AdvancedImageProfile>>? = null,
) : AdvancedImageProfileRepository {
    internal val profilesFlow: RemoteCachedFlow<List<AdvancedImageProfile>> =
        remoteObservedFlow(stream, InvalidateScopes.IMAGE_GEN, diskSlot = diskSlot) { client.get("/creation/image-profiles") }

    override val profiles: Flow<List<AdvancedImageProfile>> = profilesFlow

    override suspend fun access(id: String): AdvancedImageAccess? =
        client.getOrNull<AdvancedImageAccessDto>("/creation/image-profiles/${enc(id)}/access")
            ?.let { AdvancedImageAccess(it.profile, it.apiKey) }

    override suspend fun save(profile: AdvancedImageProfile, apiKey: String) {
        client.put<AdvancedImageAccessDto, BoolResponseDto>("/creation/image-profiles", AdvancedImageAccessDto(profile, apiKey))
        profilesFlow.refreshNow()
    }

    override suspend fun delete(id: String) {
        client.delete<BoolResponseDto>("/creation/image-profiles/${enc(id)}")
        profilesFlow.refreshNow()
    }
}

internal class RemoteVideoProfileRepository(
    private val client: RemoteHttpClient,
    private val stream: ServerEventStream,
    diskSlot: SwrDiskSlot<List<VideoProfile>>? = null,
) : VideoProfileRepository {
    internal val profilesFlow: RemoteCachedFlow<List<VideoProfile>> =
        remoteObservedFlow(stream, InvalidateScopes.VIDEO_GEN, diskSlot = diskSlot) { client.get("/creation/video-profiles") }

    override val profiles: Flow<List<VideoProfile>> = profilesFlow

    override suspend fun access(id: String): VideoAccess? =
        client.getOrNull<VideoAccessDto>("/creation/video-profiles/${enc(id)}/access")
            ?.let { VideoAccess(it.profile, it.apiKey) }

    override suspend fun save(profile: VideoProfile, apiKey: String) {
        client.put<VideoAccessDto, BoolResponseDto>("/creation/video-profiles", VideoAccessDto(profile, apiKey))
        profilesFlow.refreshNow()
    }

    override suspend fun delete(id: String) {
        client.delete<BoolResponseDto>("/creation/video-profiles/${enc(id)}")
        profilesFlow.refreshNow()
    }
}

internal class RemoteImageGenerationRepository(
    private val client: RemoteHttpClient,
) : ImageGenerationRepository {
    override suspend fun generate(provider: Provider, modelName: String, prompt: String): ByteArray =
        client.postJsonForBytes("/creation/image/simple", SimpleImageGenRequestDto(provider, modelName, prompt))
}

internal class RemoteAdvancedImageGenerationRepository(
    private val client: RemoteHttpClient,
) : AdvancedImageGenerationRepository {
    override suspend fun <T> consume(
        access: AdvancedImageAccess,
        prompt: String,
        aspectRatio: String,
        deliver: suspend (ImageBytes) -> T,
    ): T {
        val bytes = client.postJsonForBytes(
            "/creation/image/advanced",
            AdvancedImageGenRequestDto(access.profile, access.apiKey, prompt, aspectRatio),
        )
        return deliver(ImageBytes { it.write(bytes) })
    }
}

internal class RemoteComfyDefinitions(
    private val client: RemoteHttpClient,
) : ComfyDefinitions {
    override suspend fun read(base: String, key: String): JsonObject =
        client.post("/creation/comfy/definitions", ComfyDefinitionsRequestDto(base, key))
}

internal class RemoteComfyProfileTest(
    private val client: RemoteHttpClient,
) : ComfyProfileTest {
    override suspend fun verify(
        base: String,
        key: String,
        graph: ComfyWorkflow,
        args: JsonObject,
        video: Boolean,
    ): String = client.post<ComfyProfileTestRequestDto, StringValueDto>(
        "/creation/comfy/verify",
        ComfyProfileTestRequestDto(base, key, graph, args, video),
    ).value.orEmpty()
}

internal class RemoteComfyImageJobs(
    private val client: RemoteHttpClient,
    private val stream: ServerEventStream,
) : ComfyImageJobs {
    internal val jobsFlow: RemoteCachedFlow<List<ImageJob>> =
        remoteObservedFlow(stream, InvalidateScopes.IMAGE_GEN) {
            client.get<List<ComfyImageJobDto>>("/creation/comfy/jobs").map { it.toDomain() }
        }

    override val jobs: Flow<List<ImageJob>> = jobsFlow

    override suspend fun submit(
        source: ImageCreationSource,
        args: JsonObject,
        owner: String,
        operation: String,
        offer: ComfyOffer?,
    ): ImageJob {
        val dto: ComfyImageJobDto = client.post(
            "/creation/comfy/jobs/submit",
            ComfyImageJobSubmitDto(source, args, owner, operation, offer),
        )
        jobsFlow.refreshNow()
        return dto.toDomain()
    }

    override suspend fun get(id: String, owner: String): ImageJob? =
        client.getOrNull<ComfyImageJobDto>("/creation/comfy/jobs/${enc(id)}?owner=${enc(owner)}")?.toDomain()

    override suspend fun resume(id: String, owner: String) {
        client.postEmpty<BoolResponseDto>("/creation/comfy/jobs/${enc(id)}/resume?owner=${enc(owner)}")
        jobsFlow.refreshNow()
    }

    override suspend fun run() = Unit

    private fun ComfyImageJobDto.toDomain() = ImageJob(id = id, owner = owner, state = state, detail = detail, image = image)
}

internal class RemoteVideoGenerationService(
    private val client: RemoteHttpClient,
    private val stream: ServerEventStream,
    private val videoCacheDir: File,
) : VideoGenerationService {
    internal val tasksFlow: RemoteCachedFlow<List<VideoTask>> =
        remoteObservedFlow(stream, InvalidateScopes.VIDEO_GEN) {
            client.get<List<VideoTaskDto>>("/creation/videos").map { it.toDomain() }
        }

    override val tasks: Flow<List<VideoTask>> = tasksFlow

    override fun observe(id: String): Flow<VideoTask?> =
        tasksFlow.map { list -> list.firstOrNull { it.id == id } }

    override suspend fun submit(profileId: String, prompt: String, owner: String, operation: String): VideoTask {
        val dto: VideoTaskDto = client.post("/creation/videos/submit", VideoSubmitDto(profileId, prompt, owner, operation))
        tasksFlow.refreshNow()
        return dto.toDomain()
    }

    override suspend fun offer(id: String): ComfyOffer? =
        client.getOrNull("/creation/videos/profiles/${enc(id)}/offer")

    override suspend fun workflow(profileId: String): ComfyWorkflow? =
        client.getOrNull("/creation/videos/profiles/${enc(profileId)}/workflow")

    override suspend fun submitBound(
        profileId: String,
        prompt: String,
        owner: String,
        operation: String,
        arguments: JsonObject,
        offer: ComfyOffer?,
    ): VideoTask {
        val dto: VideoTaskDto = client.post(
            "/creation/videos/submit",
            VideoSubmitDto(profileId, prompt, owner, operation, arguments, offer),
        )
        tasksFlow.refreshNow()
        return dto.toDomain()
    }

    override suspend fun find(id: String, owner: String): VideoTask? =
        client.getOrNull<VideoTaskDto>("/creation/videos/${enc(id)}/find?owner=${enc(owner)}")?.toDomain()

    override suspend fun stopTracking(id: String) {
        client.postEmpty<BoolResponseDto>("/creation/videos/${enc(id)}/stop")
        tasksFlow.refreshNow()
    }

    override suspend fun resume(id: String) {
        client.postEmpty<BoolResponseDto>("/creation/videos/${enc(id)}/resume")
        tasksFlow.refreshNow()
    }

    private fun cachedVideoFile(taskId: String): File {
        val safeId = taskId.replace(Regex("[^a-zA-Z0-9_-]"), "_").ifBlank { "video" }
        return File(videoCacheDir, "$safeId.mp4")
    }

    override suspend fun removeWork(id: String) {
        client.delete<BoolResponseDto>("/creation/videos/${enc(id)}")
        cachedVideoFile(id).delete()
        tasksFlow.refreshNow()
    }

    override fun file(task: VideoTask): File? {
        if (task.phase != VideoPhase.DONE) return null
        val cached = cachedVideoFile(task.id)
        if (cached.isFile && cached.length() > 0L) return cached
        return runCatching {
            videoCacheDir.mkdirs()
            val tmp = File(videoCacheDir, "${cached.name}.${System.nanoTime()}.tmp")
            try {
                client.openGetStreamBlocking("/creation/videos/${enc(task.id)}/file").use { input ->
                    tmp.outputStream().use { input.copyTo(it) }
                }
                if (!tmp.renameTo(cached)) {
                    tmp.copyTo(cached, overwrite = true)
                    tmp.delete()
                }
                cached
            } catch (t: Throwable) {
                tmp.delete()
                throw t
            }
        }.getOrNull()
    }

    private fun VideoTaskDto.toDomain() = VideoTask(
        id = id,
        owner = owner,
        prompt = prompt,
        profileName = profileName,
        phase = VideoPhase.entries.firstOrNull { it.name == phase } ?: VideoPhase.PENDING,
        detail = detail,
        updated = updated,
        durationMs = durationMs,
        width = width,
        height = height,
    )
}

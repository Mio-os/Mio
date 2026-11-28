package com.mine.mio.core.remote

import com.mine.mio.core.comfy.ComfyOffer
import com.mine.mio.core.comfy.ComfyWorkflow
import com.mine.mio.core.domain.attachment.ImageBytes
import com.mine.mio.core.domain.generation.ComfyDefinitions
import com.mine.mio.core.domain.generation.ComfyImageJobs
import com.mine.mio.core.domain.generation.ComfyProfileTest
import com.mine.mio.core.domain.generation.ImageJob
import com.mine.mio.core.domain.generation.VideoGenerationService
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
import com.mine.mio.core.domain.repository.VoiceProfilesRepository
import com.mine.mio.core.model.Provider
import com.mine.mio.core.model.VoiceProfile
import com.mine.mio.core.model.VoiceProtocol
import com.mine.mio.core.model.generation.AdvancedImageProfile
import com.mine.mio.core.model.generation.ImageCreationSource
import com.mine.mio.core.model.generation.VideoProfile
import java.io.File
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.serialization.json.JsonObject

@OptIn(ExperimentalCoroutinesApi::class)
class SwitchableVoiceProfilesRepository(private val router: BackendRouter) : VoiceProfilesRepository {
    override val profiles: Flow<List<VoiceProfile>> = router.activeBackend.flatMapLatest { it.voiceProfiles.profiles }
    override suspend fun save(profiles: List<VoiceProfile>) = router.current.voiceProfiles.save(profiles)
}

class SwitchableAsrRepository(private val router: BackendRouter) : AsrRepository {
    override suspend fun transcribe(
        provider: Provider,
        modelName: String,
        audio: ByteArray,
        fileName: String,
        language: String,
        prompt: String,
        protocol: VoiceProtocol,
    ): String = router.current.asr.transcribe(provider, modelName, audio, fileName, language, prompt, protocol)
}

class SwitchableTtsRepository(private val router: BackendRouter) : TtsRepository {
    override suspend fun synthesize(
        provider: Provider,
        modelName: String,
        voice: String,
        text: String,
        responseFormat: String,
        protocol: VoiceProtocol,
        instruction: String,
    ): ByteArray = router.current.tts.synthesize(provider, modelName, voice, text, responseFormat, protocol, instruction)

    override fun streamPcm(
        provider: Provider,
        modelName: String,
        voice: String,
        text: String,
        protocol: VoiceProtocol,
        instruction: String,
    ): Flow<ByteArray> = router.current.tts.streamPcm(provider, modelName, voice, text, protocol, instruction)
}

class SwitchableGeminiVoicesRepository(private val router: BackendRouter) : GeminiVoicesRepository {
    override suspend fun list(profile: VoiceProfile): List<GeminiVoice> = router.current.geminiVoices.list(profile)
    override suspend fun replicate(profile: VoiceProfile, name: String, sample: ByteArray, consent: ByteArray): GeminiVoice =
        router.current.geminiVoices.replicate(profile, name, sample, consent)
}

@OptIn(ExperimentalCoroutinesApi::class)
class SwitchableAdvancedImageProfileRepository(private val router: BackendRouter) : AdvancedImageProfileRepository {
    override val profiles: Flow<List<AdvancedImageProfile>> =
        router.activeBackend.flatMapLatest { it.advancedImageProfiles.profiles }
    override suspend fun access(id: String): AdvancedImageAccess? = router.current.advancedImageProfiles.access(id)
    override suspend fun save(profile: AdvancedImageProfile, apiKey: String) =
        router.current.advancedImageProfiles.save(profile, apiKey)
    override suspend fun delete(id: String) = router.current.advancedImageProfiles.delete(id)
}

@OptIn(ExperimentalCoroutinesApi::class)
class SwitchableVideoProfileRepository(private val router: BackendRouter) : VideoProfileRepository {
    override val profiles: Flow<List<VideoProfile>> =
        router.activeBackend.flatMapLatest { it.videoProfiles.profiles }
    override suspend fun access(id: String): VideoAccess? = router.current.videoProfiles.access(id)
    override suspend fun save(profile: VideoProfile, apiKey: String) =
        router.current.videoProfiles.save(profile, apiKey)
    override suspend fun delete(id: String) = router.current.videoProfiles.delete(id)
}

class SwitchableImageGenerationRepository(private val router: BackendRouter) : ImageGenerationRepository {
    override suspend fun generate(provider: Provider, modelName: String, prompt: String): ByteArray =
        router.current.imageGeneration.generate(provider, modelName, prompt)
}

class SwitchableAdvancedImageGenerationRepository(private val router: BackendRouter) : AdvancedImageGenerationRepository {
    override suspend fun <T> consume(
        access: AdvancedImageAccess,
        prompt: String,
        aspectRatio: String,
        deliver: suspend (ImageBytes) -> T,
    ): T = router.current.advancedImageGeneration.consume(access, prompt, aspectRatio, deliver)
}

class SwitchableComfyDefinitions(private val router: BackendRouter) : ComfyDefinitions {
    override suspend fun read(base: String, key: String): JsonObject = router.current.comfyDefinitions.read(base, key)
}

class SwitchableComfyProfileTest(private val router: BackendRouter) : ComfyProfileTest {
    override suspend fun verify(
        base: String,
        key: String,
        graph: ComfyWorkflow,
        args: JsonObject,
        video: Boolean,
    ): String = router.current.comfyProfileTest.verify(base, key, graph, args, video)
}

@OptIn(ExperimentalCoroutinesApi::class)
class SwitchableComfyImageJobs(private val router: BackendRouter) : ComfyImageJobs {
    private val cur get() = router.current.comfyImageJobs
    override val jobs: Flow<List<ImageJob>> = router.activeBackend.flatMapLatest { it.comfyImageJobs.jobs }
    override suspend fun submit(
        source: ImageCreationSource,
        args: JsonObject,
        owner: String,
        operation: String,
        offer: ComfyOffer?,
    ): ImageJob = cur.submit(source, args, owner, operation, offer)
    override suspend fun get(id: String, owner: String): ImageJob? = cur.get(id, owner)
    override suspend fun resume(id: String, owner: String) = cur.resume(id, owner)
    override suspend fun run() = cur.run()
}

@OptIn(ExperimentalCoroutinesApi::class)
class SwitchableVideoGenerationService(private val router: BackendRouter) : VideoGenerationService {
    private val cur get() = router.current.videoGeneration
    override val tasks: Flow<List<VideoTask>> = router.activeBackend.flatMapLatest { it.videoGeneration.tasks }
    override fun observe(id: String): Flow<VideoTask?> = router.activeBackend.flatMapLatest { it.videoGeneration.observe(id) }
    override suspend fun submit(profileId: String, prompt: String, owner: String, operation: String): VideoTask =
        cur.submit(profileId, prompt, owner, operation)
    override suspend fun offer(id: String): ComfyOffer? = cur.offer(id)
    override suspend fun workflow(profileId: String): ComfyWorkflow? = cur.workflow(profileId)
    override suspend fun submitBound(
        profileId: String,
        prompt: String,
        owner: String,
        operation: String,
        arguments: JsonObject,
        offer: ComfyOffer?,
    ): VideoTask = cur.submitBound(profileId, prompt, owner, operation, arguments, offer)
    override suspend fun find(id: String, owner: String): VideoTask? = cur.find(id, owner)
    override suspend fun stopTracking(id: String) = cur.stopTracking(id)
    override suspend fun resume(id: String) = cur.resume(id)
    override suspend fun removeWork(id: String) = cur.removeWork(id)
    override fun file(task: VideoTask): File? = cur.file(task)
}

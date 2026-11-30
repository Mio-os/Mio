package com.mine.mio.server

import com.mine.mio.core.domain.repository.AdvancedImageAccess
import com.mine.mio.core.model.Provider
import com.mine.mio.core.model.ProviderType
import com.mine.mio.core.model.VoiceKind
import com.mine.mio.core.model.VoiceProfile
import com.mine.mio.core.model.VoiceProtocol
import com.mine.mio.core.model.generation.AdvancedImageProfile
import com.mine.mio.core.model.generation.AdvancedImageProtocol
import com.mine.mio.core.model.generation.VideoProfile
import com.mine.mio.core.model.generation.VideoProtocol
import com.mine.mio.core.remote.BackendHandle
import com.mine.mio.core.remote.BackendRouter
import com.mine.mio.core.remote.InMemoryServerNodeStore
import com.mine.mio.core.remote.SwitchableAdvancedImageGenerationRepository
import com.mine.mio.core.remote.SwitchableAdvancedImageProfileRepository
import com.mine.mio.core.remote.SwitchableAsrRepository
import com.mine.mio.core.remote.SwitchableComfyDefinitions
import com.mine.mio.core.remote.SwitchableComfyImageJobs
import com.mine.mio.core.remote.SwitchableImageGenerationRepository
import com.mine.mio.core.remote.SwitchableTtsRepository
import com.mine.mio.core.remote.SwitchableVideoGenerationService
import com.mine.mio.core.remote.SwitchableVideoProfileRepository
import com.mine.mio.core.remote.SwitchableVoiceProfilesRepository
import com.mine.mio.core.server.api.LOCAL_NODE_ID
import com.mine.mio.core.server.api.ServerNodeProfile
import com.sun.net.httpserver.HttpServer
import java.io.ByteArrayOutputStream
import java.io.File
import java.net.InetSocketAddress
import java.util.Base64
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.io.TempDir
import org.koin.core.Koin

/**
 * #129 P3 端到端多媒体全云端闭环回归测试：
 * 启动双真实 HeadlessMioServer（本机 + 远端）+ 回环模拟上游（ASR / TTS / OpenAI 生图 / ComfyUI object_info），
 * 验证语音与创作库 12 项服务通过 Switchable* 全部在远端节点执行且切回本机零污染。
 */
class P3FullRemoteIsolationTest {

    @Test
    fun `p3 voice and creation services run strictly on remote node without touching local node`(@TempDir tempDir: File) = runBlocking {
        val localDir = File(tempDir, "local")
        val remoteDir = File(tempDir, "remote")
        val cacheDir = File(tempDir, "cache")
        val fakeAudio = byteArrayOf(0x49, 0x44, 0x33, 0x03, 0x00, 0x11, 0x22, 0x33)
        // 1x1 透明 PNG
        val tinyPng = Base64.getDecoder().decode(
            "iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAYAAAAfFcSJAAAADUlEQVR42mP8z8BQDwAEhQGAhKmMIQAAAABJRU5ErkJggg==",
        )
        val tinyPngB64 = Base64.getEncoder().encodeToString(tinyPng)

        val mockUpstream = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0).apply {
            createContext("/audio/transcriptions") { ex ->
                val body = """{"text":"hello from cloud asr"}""".toByteArray()
                ex.responseHeaders.add("Content-Type", "application/json")
                ex.sendResponseHeaders(200, body.size.toLong())
                ex.responseBody.use { it.write(body) }
            }
            createContext("/audio/speech") { ex ->
                ex.responseHeaders.add("Content-Type", "audio/mpeg")
                ex.sendResponseHeaders(200, fakeAudio.size.toLong())
                ex.responseBody.use { it.write(fakeAudio) }
            }
            createContext("/images/generations") { ex ->
                val body = """{"data":[{"b64_json":"$tinyPngB64"}]}""".toByteArray()
                ex.responseHeaders.add("Content-Type", "application/json")
                ex.sendResponseHeaders(200, body.size.toLong())
                ex.responseBody.use { it.write(body) }
            }
            createContext("/object_info") { ex ->
                val body = """{"KSampler":{"input":{"required":{"seed":["INT",{"default":0}]}}}}""".toByteArray()
                ex.responseHeaders.add("Content-Type", "application/json")
                ex.sendResponseHeaders(200, body.size.toLong())
                ex.responseBody.use { it.write(body) }
            }
            start()
        }

        val localServer = HeadlessMioServer.start(
            ServerLaunchOptions(localDir, host = "127.0.0.1", port = 0, explicitToken = "local-tok", explicitName = "Local"),
        )
        val remoteServer = HeadlessMioServer.start(
            ServerLaunchOptions(remoteDir, host = "127.0.0.1", port = 0, explicitToken = "remote-tok", explicitName = "Remote"),
        )
        try {
            val router = BackendRouter(backendHandleFrom(localServer.koin, LOCAL_NODE_ID), InMemoryServerNodeStore(), cacheDir)
            val remotePort = remoteServer.actualPort()
            val profile = ServerNodeProfile(id = "r3", name = "Remote", baseUrl = "http://127.0.0.1:$remotePort", token = "remote-tok")
            assertTrue(router.switchToRemote(profile).isSuccess)

            val upstreamBase = "http://127.0.0.1:${mockUpstream.address.port}"
            val voiceProfiles = SwitchableVoiceProfilesRepository(router)
            val asr = SwitchableAsrRepository(router)
            val tts = SwitchableTtsRepository(router)
            val imageProfiles = SwitchableAdvancedImageProfileRepository(router)
            val videoProfiles = SwitchableVideoProfileRepository(router)
            val simpleImageGen = SwitchableImageGenerationRepository(router)
            val advImageGen = SwitchableAdvancedImageGenerationRepository(router)
            val comfyDefs = SwitchableComfyDefinitions(router)
            val comfyJobs = SwitchableComfyImageJobs(router)
            val videos = SwitchableVideoGenerationService(router)

            // P3.1: 语音配置 + ASR + TTS 全部落在远端节点
            val vp = VoiceProfile(
                id = "vp-cloud-1",
                name = "Cloud Voice",
                kind = VoiceKind.TTS,
                protocol = VoiceProtocol.OpenAICompat,
                baseUrl = upstreamBase,
                apiKey = "sk-voice",
                model = "tts-1",
                voice = "alloy",
                enabled = true,
            )
            voiceProfiles.save(listOf(vp))
            assertTrue(voiceProfiles.profiles.first { list -> list.any { it.id == "vp-cloud-1" } }.any { it.id == "vp-cloud-1" })

            val speechProvider = Provider(
                id = "p-voice",
                name = "MockVoice",
                type = ProviderType.OpenAI,
                apiKey = "sk-voice",
                baseUrl = upstreamBase,
                path = "/audio/speech",
            )
            val asrText = asr.transcribe(speechProvider.copy(path = "/audio/transcriptions"), "whisper-1", byteArrayOf(1, 2, 3, 4))
            assertEquals("hello from cloud asr", asrText)
            val ttsBytes = tts.synthesize(speechProvider, "tts-1", "alloy", "你好远端")
            assertContentEquals(fakeAudio, ttsBytes)

            // P3.2: 高级图片配置 + 简单/高级生图 + ComfyUI 定义与任务 + 视频配置与任务
            val imgProfile = AdvancedImageProfile(
                id = "img-cloud-1",
                name = "Cloud Image",
                baseUrl = upstreamBase,
                wireId = "gpt-image-1",
                aspectRatio = "1:1",
                protocol = AdvancedImageProtocol.OPENAI_IMAGES,
            )
            imageProfiles.save(imgProfile, "sk-img")
            assertTrue(imageProfiles.profiles.first { list -> list.any { it.id == "img-cloud-1" } }.any { it.id == "img-cloud-1" })
            val imgAccess = imageProfiles.access("img-cloud-1")
            assertNotNull(imgAccess)
            assertEquals("sk-img", imgAccess.apiKey)

            val simplePng = simpleImageGen.generate(speechProvider.copy(path = "/images/generations"), "dall-e-3", "a cat")
            assertContentEquals(tinyPng, simplePng)

            val advOut = ByteArrayOutputStream()
            advImageGen.consume(AdvancedImageAccess(imgProfile, "sk-img"), "a star", "1:1") { it.writeTo(advOut) }
            assertContentEquals(tinyPng, advOut.toByteArray())

            val defs = comfyDefs.read(upstreamBase, "")
            assertTrue("KSampler" in defs.keys)
            assertNotNull(comfyJobs.jobs.first())

            val vidProfile = VideoProfile(
                id = "vid-cloud-1",
                name = "Cloud Video",
                baseUrl = upstreamBase,
                wireId = "seedance-1",
                aspectRatio = "16:9",
                protocol = VideoProtocol.SEEDANCE,
            )
            videoProfiles.save(vidProfile, "sk-vid")
            assertTrue(videoProfiles.profiles.first { list -> list.any { it.id == "vid-cloud-1" } }.any { it.id == "vid-cloud-1" })
            val vidAccess = videoProfiles.access("vid-cloud-1")
            assertNotNull(vidAccess)
            assertEquals("sk-vid", vidAccess.apiKey)
            val submitted = videos.submit("vid-cloud-1", "a sunset", "library", "op-1")
            assertEquals("Cloud Video", submitted.profileName)
            assertNotNull(videos.find(submitted.id, "library"))
            videos.stopTracking(submitted.id)
            videos.removeWork(submitted.id)

            // 切回本机：验证本机节点 0 污染
            assertTrue(router.switchToLocal().isSuccess)
            assertTrue(voiceProfiles.profiles.first().none { it.id == "vp-cloud-1" })
            assertTrue(imageProfiles.profiles.first().none { it.id == "img-cloud-1" })
            assertTrue(videoProfiles.profiles.first().none { it.id == "vid-cloud-1" })
        } finally {
            localServer.close()
            remoteServer.close()
            mockUpstream.stop(0)
        }
    }

    private fun backendHandleFrom(koin: Koin, nodeId: String) = BackendHandle(
        nodeId = nodeId,
        isRemote = false,
        providers = koin.get(),
        models = koin.get(),
        assistants = koin.get(),
        sessions = koin.get(),
        messages = koin.get(),
        config = koin.get(),
        selection = koin.get(),
        sessionFork = koin.get(),
        sessionSend = koin.get(),
        sessionLifecycle = koin.get(),
        agentCommands = koin.get(),
        agentQueries = koin.get(),
        agentInteractions = koin.get(),
        agentPresentation = koin.get(),
        timelineUpdates = koin.get(),
        sessionPermissions = koin.get(),
        todos = koin.get(),
        workEnvs = koin.get(),
        workEnvFiles = koin.get(),
        knowledgeBases = koin.get(),
        knowledgeIndex = koin.get(),
        memory = koin.get(),
        presets = koin.get(),
        worldBooks = koin.get(),
        regexes = koin.get(),
        regexGroups = koin.get(),
        skills = koin.get(),
        mcpServers = koin.get(),
        flows = koin.get(),
        flowExecutions = koin.get(),
        automations = koin.get(),
        manualAutomation = koin.get(),
        automationResultNotices = koin.get(),
        media = koin.get(),
        usageStats = koin.get(),
        storageStats = koin.get(),
        remoteModels = koin.get(),
        chatStream = koin.get(),
        linuxEnv = koin.get(),
        dataBackup = koin.get(),
        storageCleaner = koin.get(),
        attachments = koin.get(),
        nodeFiles = koin.get(),
        toolSettings = koin.get(),
        toolDescriptions = koin.get(),
        webSearchSettings = koin.get(),
        webSearch = koin.get(),
        networkLogs = koin.get(),
        sessionLogs = koin.get(),
        plugins = koin.get(),
        pluginRuntimeStatus = koin.get(),
        voiceProfiles = koin.get(),
        asr = koin.get(),
        tts = koin.get(),
        geminiVoices = koin.get(),
        advancedImageProfiles = koin.get(),
        videoProfiles = koin.get(),
        imageGeneration = koin.get(),
        advancedImageGeneration = koin.get(),
        comfyDefinitions = koin.get(),
        comfyProfileTest = koin.get(),
        comfyImageJobs = koin.get(),
        videoGeneration = koin.get(),
    )
}

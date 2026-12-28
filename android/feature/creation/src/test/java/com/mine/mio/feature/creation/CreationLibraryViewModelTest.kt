package com.mine.mio.feature.creation

import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.viewModelScope
import com.mine.mio.core.comfy.ComfyOffer
import com.mine.mio.core.comfy.ComfyWorkflow
import com.mine.mio.core.domain.attachment.ImageBytes
import com.mine.mio.core.domain.generation.*
import com.mine.mio.core.domain.repository.*
import com.mine.mio.core.model.*
import com.mine.mio.core.model.generation.*
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.test.*
import kotlinx.serialization.json.JsonObject
import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.DynamicTest
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.TestFactory
import java.io.File
import java.io.IOException
import java.lang.reflect.Proxy

@OptIn(ExperimentalCoroutinesApi::class)
class CreationLibraryViewModelTest {
    private inline fun <reified T> stub(crossinline body: (String, Array<out Any?>) -> Any?): T =
        Proxy.newProxyInstance(T::class.java.classLoader, arrayOf(T::class.java)) { _, method, args ->
            body(method.name, args.orEmpty())
        } as T

    @TestFactory fun sourceBoundaries() = ImageCreationMode.entries.flatMap { mode ->
        listOf("success", "deleted", "network failure", "publication failure", "restore", "cancel").map { scenario ->
            generationTest(mode, scenario, AdvancedImageProtocol.GEMINI)
        }
    }

    @TestFactory fun allAdvancedProfilesPublishThroughLibrary() = AdvancedImageProtocol.entries.map {
        generationTest(ImageCreationMode.ADVANCED, "success", it)
    }

    private fun generationTest(mode: ImageCreationMode, scenario: String, protocol: AdvancedImageProtocol) =
        DynamicTest.dynamicTest("$mode $scenario $protocol") {
            val dispatcher = StandardTestDispatcher()
            Dispatchers.setMain(dispatcher)
            try {
                runTest(dispatcher) { verify(mode, scenario, protocol) }
            } finally {
                Dispatchers.resetMain()
            }
        }

    private suspend fun TestScope.verify(mode: ImageCreationMode, scenario: String, protocol: AdvancedImageProtocol) {
        val model = ModelInfo("shared:id", "wire", "同名来源", "open", type = ModelType.IMAGE)
        val profile = AdvancedImageProfile(model.id, model.displayName, "https://image.test/v1beta", "wire", protocol = protocol)
        val modelRows = MutableSharedFlow<List<ModelInfo>>(replay = 1)
        val profileRows = MutableSharedFlow<List<AdvancedImageProfile>>(replay = 1)
        val models = stub<ModelRepository> { method, args -> when (method) {
            "getModels" -> modelRows
            "getById" -> modelRows.replayCache.single().find { it.id == args.first() }
            else -> error(method)
        } }
        val profiles = stub<AdvancedImageProfileRepository> { method, args -> when (method) {
            "getProfiles" -> profileRows
            "access" -> profileRows.replayCache.single().find { it.id == args.first() }?.let { AdvancedImageAccess(it, "private-key") }
            else -> error(method)
        } }
        val providers = stub<ProviderRepository> { method, args ->
            check(method == "getById" && args.first() == "open")
            Provider("open", "o", ProviderType.OpenAI)
        }
        val calls = mutableListOf<Pair<ImageCreationMode, String>>()
        val release = CompletableDeferred<Unit>()
        suspend fun request(source: ImageCreationMode, prompt: String) {
            calls.add(source to prompt)
            release.await()
            if (scenario == "cancel") throw CancellationException()
            check(scenario != "network failure" || calls.size > 1)
        }
        val simpleTransport = object : ImageGenerationRepository {
            override suspend fun generate(provider: Provider, modelName: String, prompt: String): ByteArray {
                request(ImageCreationMode.SIMPLE, prompt)
                return byteArrayOf(1)
            }
        }
        val advancedTransport = object : AdvancedImageGenerationRepository {
            override suspend fun <T> consume(access: AdvancedImageAccess, prompt: String,
                aspectRatio: String, deliver: suspend (ImageBytes) -> T): T {
                assertEquals(protocol, access.profile.protocol)
                assertEquals("private-key", access.apiKey)
                request(ImageCreationMode.ADVANCED, prompt)
                return deliver(ImageBytes { it.write(1) })
            }
        }
        val selected = CreationSourceRef(mode, model.id)
        val other = selected.copy(mode = ImageCreationMode.entries.single { it != mode })
        val previous = ImageCreationSource(mode, model.id, ImageCreationOrigin.TOOLCALL, "existing")
        val images = MutableStateFlow(listOf(MediaImageEntry("gallery"), MediaImageEntry("tool", creation = previous)))
        val media = stub<MediaRepository> { method, args -> when (method) {
            "images" -> images
            "publishCreation" -> {
                check(scenario != "publication failure" || calls.size > 1)
                images.value = listOf(MediaImageEntry("work", creation = args[1] as ImageCreationSource)) + images.value
                StoredMediaImage("work", File("unused"))
            }
            else -> error(method)
        } }
        fun viewModel(saved: SavedStateHandle) = CreationLibraryViewModel(models, profiles,
            SimpleImageGenerationService(models, providers, simpleTransport),
            AdvancedImageGenerationService(profiles, advancedTransport), media, saved)
        val saved = SavedStateHandle()
        var vm = viewModel(saved)
        try {
            vm.editPrompt("  cat  ")
            vm.generate()
            runCurrent()
            assertEquals("  cat  ", vm.state.value.prompt)
            assertNull(vm.state.value.selection)
            assertFalse(vm.state.value.canGenerate)
            modelRows.emit(listOf(model, model.copy(id = "chat", type = ModelType.CHAT)))
            profileRows.emit(listOf(profile))
            runCurrent()
            assertEquals(mapOf(model.id to model.displayName), vm.state.value.models)
            assertEquals(mapOf(profile.id to profile.name), vm.state.value.profiles)
            assertEquals(listOf("tool"), vm.state.value.works.map { it.reference })
            assertFalse(vm.state.value.canGenerate)
            listOf(selected, other, selected).forEach(vm::selectSource)
            vm.editPrompt(" \n ")
            vm.generate()
            assertFalse(vm.state.value.canGenerate)
            vm.editPrompt("  cat  ")
            assertTrue(vm.state.value.canGenerate)
            if (scenario == "restore") {
                val restored = SavedStateHandle(saved.keys().associateWith { saved.get<Any>(it) })
                vm.viewModelScope.cancel()
                vm = viewModel(restored)
                assertEquals(selected, vm.state.value.selection)
                assertEquals("  cat  ", vm.state.value.prompt)
                assertFalse(vm.state.value.sourceMissing)
                assertFalse(vm.state.value.canGenerate)
                runCurrent()
                assertTrue(vm.state.value.canGenerate)
                assertTrue(calls.isEmpty())
                return
            }
            if (scenario == "deleted") {
                if (mode == ImageCreationMode.SIMPLE) modelRows.emit(emptyList()) else profileRows.emit(emptyList())
                runCurrent()
                vm.generate()
                runCurrent()
                assertTrue(vm.state.value.sourceMissing)
                assertFalse(vm.state.value.canGenerate)
                assertEquals(selected, vm.state.value.selection)
                assertEquals("  cat  ", vm.state.value.prompt)
                assertTrue(calls.isEmpty())
                vm.selectSource(other)
                assertTrue(vm.state.value.canGenerate)
                return
            }
            vm.generate()
            vm.generate()
            vm.selectSource(other)
            vm.editPrompt("next draft")
            runCurrent()
            assertTrue(vm.state.value.busy)
            assertFalse(vm.state.value.canGenerate)
            assertEquals(listOf(mode to "cat"), calls)
            release.complete(Unit)
            runCurrent()
            assertEquals("next draft", vm.state.value.prompt)
            assertEquals(other, vm.state.value.selection)
            assertTrue(vm.state.value.canGenerate)
            if (scenario == "cancel") {
                assertNull(vm.state.value.feedback)
                assertEquals(listOf("tool"), vm.state.value.works.map { it.reference })
                return
            }
            if (scenario.endsWith("failure")) {
                assertEquals(listOf("tool"), vm.state.value.works.map { it.reference })
                assertTrue(vm.state.value.feedback is CreationFeedback.Failure)
                assertEquals(1, calls.size)
                vm.selectSource(selected)
                vm.editPrompt("  cat  ")
                vm.generate()
                runCurrent()
                assertEquals(listOf(mode to "cat", mode to "cat"), calls)
            }
            assertEquals(CreationFeedback.Saved, vm.state.value.feedback)
            assertEquals(listOf("work", "tool"), vm.state.value.works.map { it.reference })
            assertEquals(ImageCreationSource(mode, model.id, ImageCreationOrigin.LIBRARY, "cat"), vm.state.value.works.first().creation)
        } finally {
            vm.viewModelScope.cancel()
            runCurrent()
        }
    }

    @Test
    fun `trackedImageJobId从任务列表消失后必须复位busy避免永久死锁`() {
        val dispatcher = StandardTestDispatcher()
        Dispatchers.setMain(dispatcher)
        try {
            runTest(dispatcher) {
                val workflowProfile = AdvancedImageProfile(
                    id = "comfy-1",
                    name = "Comfy工作流",
                    baseUrl = "https://comfy.test",
                    wireId = "",
                    protocol = AdvancedImageProtocol.COMFYUI,
                    workflow = ComfyWorkflow(),
                )
                val jobsFlow = MutableStateFlow<List<ImageJob>>(emptyList())
                val comfyJobs = object : ComfyImageJobs {
                    override val jobs: Flow<List<ImageJob>> = jobsFlow
                    override suspend fun submit(
                        source: ImageCreationSource,
                        args: JsonObject,
                        owner: String,
                        operation: String,
                        offer: ComfyOffer?,
                    ): ImageJob {
                        val submitted = ImageJob(id = "job-1", owner = owner, state = "排队中")
                        jobsFlow.value = listOf(submitted)
                        return submitted
                    }

                    override suspend fun get(id: String, owner: String): ImageJob? = null
                    override suspend fun resume(id: String, owner: String) = Unit
                    override suspend fun run() = Unit
                }
                val models = stub<ModelRepository> { method, _ ->
                    if (method == "getModels") flowOf(emptyList<ModelInfo>()) else error(method)
                }
                val profiles = stub<AdvancedImageProfileRepository> { method, _ ->
                    if (method == "getProfiles") flowOf(listOf(workflowProfile)) else error(method)
                }
                val providers = stub<ProviderRepository> { method, _ -> error(method) }
                val simpleTransport = object : ImageGenerationRepository {
                    override suspend fun generate(provider: Provider, modelName: String, prompt: String) = byteArrayOf()
                }
                val advancedTransport = object : AdvancedImageGenerationRepository {
                    override suspend fun <T> consume(
                        access: AdvancedImageAccess,
                        prompt: String,
                        aspectRatio: String,
                        deliver: suspend (ImageBytes) -> T,
                    ): T = error("unused")
                }
                val media = stub<MediaRepository> { method, _ ->
                    if (method == "images") flowOf(emptyList<MediaImageEntry>()) else error(method)
                }
                val vm = CreationLibraryViewModel(
                    models = models,
                    profiles = profiles,
                    simple = SimpleImageGenerationService(models, providers, simpleTransport),
                    advanced = AdvancedImageGenerationService(profiles, advancedTransport),
                    media = media,
                    saved = SavedStateHandle(),
                    imageJobs = comfyJobs,
                )
                try {
                    runCurrent()
                    vm.selectSource(CreationSourceRef(ImageCreationMode.ADVANCED, "comfy-1"))
                    vm.generate()
                    runCurrent()
                    assertTrue(vm.state.value.busy, "提交 Comfy 任务后应进入 busy 态")
                    assertEquals(CreationFeedback.Progress("排队中"), vm.state.value.feedback)

                    // 远端任务突然消失（未进入终态直接被清理）
                    jobsFlow.value = emptyList()
                    runCurrent()

                    assertFalse(vm.state.value.busy, "任务消失后必须解锁 busy，绝不能永久死锁生成按钮")
                    assertNull(vm.state.value.feedback, "残留的进行中文案应一并清除")
                    assertTrue(vm.state.value.canGenerate)
                } finally {
                    vm.viewModelScope.cancel()
                    runCurrent()
                }
            }
        } finally {
            Dispatchers.resetMain()
        }
    }

    @Test
    fun `任务流异常后重试generate重订流且终态submit不卡死busy`() {
        val dispatcher = StandardTestDispatcher()
        Dispatchers.setMain(dispatcher)
        try {
            runTest(dispatcher) {
                val workflowProfile = AdvancedImageProfile(
                    id = "comfy-retry",
                    name = "Comfy重连",
                    baseUrl = "https://comfy.test",
                    wireId = "",
                    protocol = AdvancedImageProtocol.COMFYUI,
                    workflow = ComfyWorkflow(),
                )
                var subscribeCount = 0
                var submitCount = 0
                val triggerFirstStreamFail = CompletableDeferred<Unit>()
                val liveJobs = MutableStateFlow<List<ImageJob>>(emptyList())
                val comfyJobs = object : ComfyImageJobs {
                    override val jobs: Flow<List<ImageJob>>
                        get() {
                            subscribeCount++
                            return if (subscribeCount == 1) {
                                flow {
                                    emit(emptyList())
                                    triggerFirstStreamFail.await()
                                    throw IOException("ws dropped")
                                }
                            } else {
                                liveJobs
                            }
                        }

                    override suspend fun submit(
                        source: ImageCreationSource,
                        args: JsonObject,
                        owner: String,
                        operation: String,
                        offer: ComfyOffer?,
                    ): ImageJob {
                        submitCount++
                        return when (submitCount) {
                            1 -> ImageJob(id = "job-1", owner = owner, state = "排队中")
                            2 -> ImageJob(id = "job-2", owner = owner, state = "排队中").also {
                                liveJobs.value = listOf(it)
                            }
                            else -> ImageJob(id = "job-3", owner = owner, state = "已保存")
                        }
                    }

                    override suspend fun get(id: String, owner: String): ImageJob? = null
                    override suspend fun resume(id: String, owner: String) = Unit
                    override suspend fun run() = Unit
                }
                val models = stub<ModelRepository> { method, _ ->
                    if (method == "getModels") flowOf(emptyList<ModelInfo>()) else error(method)
                }
                val profiles = stub<AdvancedImageProfileRepository> { method, _ ->
                    if (method == "getProfiles") flowOf(listOf(workflowProfile)) else error(method)
                }
                val providers = stub<ProviderRepository> { method, _ -> error(method) }
                val simpleTransport = object : ImageGenerationRepository {
                    override suspend fun generate(provider: Provider, modelName: String, prompt: String) = byteArrayOf()
                }
                val advancedTransport = object : AdvancedImageGenerationRepository {
                    override suspend fun <T> consume(
                        access: AdvancedImageAccess,
                        prompt: String,
                        aspectRatio: String,
                        deliver: suspend (ImageBytes) -> T,
                    ): T = error("unused")
                }
                val media = stub<MediaRepository> { method, _ ->
                    if (method == "images") flowOf(emptyList<MediaImageEntry>()) else error(method)
                }
                val vm = CreationLibraryViewModel(
                    models = models,
                    profiles = profiles,
                    simple = SimpleImageGenerationService(models, providers, simpleTransport),
                    advanced = AdvancedImageGenerationService(profiles, advancedTransport),
                    media = media,
                    saved = SavedStateHandle(),
                    imageJobs = comfyJobs,
                )
                try {
                    runCurrent()
                    vm.selectSource(CreationSourceRef(ImageCreationMode.ADVANCED, "comfy-retry"))

                    // 1) 首轮提交后任务流断开：busy 复位并提示中断
                    vm.generate()
                    runCurrent()
                    assertTrue(vm.state.value.busy)
                    triggerFirstStreamFail.complete(Unit)
                    runCurrent()
                    assertFalse(vm.state.value.busy, "流断开后必须解锁 busy")
                    assertEquals(CreationFeedback.Failure("任务状态监听中断"), vm.state.value.feedback)

                    // 2) 重试 generate：必须重订任务流，终态到达后正常解锁 busy
                    vm.generate()
                    runCurrent()
                    assertEquals(2, subscribeCount, "重试提交必须重启已死亡的 jobs.jobs 收集器")
                    assertTrue(vm.state.value.busy)
                    liveJobs.value = listOf(ImageJob(id = "job-2", owner = "library", state = "已保存"))
                    runCurrent()
                    assertFalse(vm.state.value.busy, "重订流收到终态后必须解锁 busy")
                    assertEquals(CreationFeedback.Saved, vm.state.value.feedback)

                    // 3) submit 直接返回终态：不得卡死在 busy = true
                    vm.generate()
                    runCurrent()
                    assertFalse(vm.state.value.busy, "submit 直接返回终态必须立刻结算 busy = false")
                    assertEquals(CreationFeedback.Saved, vm.state.value.feedback)
                } finally {
                    vm.viewModelScope.cancel()
                    runCurrent()
                }
            }
        } finally {
            Dispatchers.resetMain()
        }
    }

    @Test
    fun `损坏的SavedStateHandle与上游流异常均安全兜底不崩溃`() {
        val dispatcher = StandardTestDispatcher()
        Dispatchers.setMain(dispatcher)
        try {
            runTest(dispatcher) {
                val failingModels = stub<ModelRepository> { method, _ ->
                    if (method == "getModels") flow<List<ModelInfo>> { throw IOException("models err") } else error(method)
                }
                val failingProfiles = stub<AdvancedImageProfileRepository> { method, _ ->
                    if (method == "getProfiles") flow<List<AdvancedImageProfile>> { throw IOException("profiles err") } else error(method)
                }
                val failingMedia = stub<MediaRepository> { method, _ ->
                    if (method == "images") flow<List<MediaImageEntry>> { throw IOException("media err") } else error(method)
                }
                val providers = stub<ProviderRepository> { method, _ -> error(method) }
                val simpleTransport = object : ImageGenerationRepository {
                    override suspend fun generate(provider: Provider, modelName: String, prompt: String) = byteArrayOf()
                }
                val advancedTransport = object : AdvancedImageGenerationRepository {
                    override suspend fun <T> consume(
                        access: AdvancedImageAccess,
                        prompt: String,
                        aspectRatio: String,
                        deliver: suspend (ImageBytes) -> T,
                    ): T = error("unused")
                }

                // 场景 1：非法枚举名；场景 2：有 mode 缺 id
                val corruptCases = listOf(
                    SavedStateHandle(mapOf("creation.sourceMode" to "NOT_A_MODE", "creation.sourceId" to "x")),
                    SavedStateHandle(mapOf("creation.sourceMode" to ImageCreationMode.SIMPLE.name)),
                )
                for (saved in corruptCases) {
                    val vm = CreationLibraryViewModel(
                        models = failingModels,
                        profiles = failingProfiles,
                        simple = SimpleImageGenerationService(failingModels, providers, simpleTransport),
                        advanced = AdvancedImageGenerationService(failingProfiles, advancedTransport),
                        media = failingMedia,
                        saved = saved,
                    )
                    try {
                        assertNull(vm.state.value.selection, "损坏的恢复态应回落 null 而非抛异常崩溃")
                        runCurrent()
                        assertTrue(vm.state.value.worksLoaded)
                    } finally {
                        vm.viewModelScope.cancel()
                        runCurrent()
                    }
                }
            }
        } finally {
            Dispatchers.resetMain()
        }
    }
}

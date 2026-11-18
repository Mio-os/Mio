package com.mine.minechat.feature.creation

import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.viewModelScope
import com.mine.minechat.core.domain.attachment.ImageBytes
import com.mine.minechat.core.domain.generation.*
import com.mine.minechat.core.domain.repository.*
import com.mine.minechat.core.model.*
import com.mine.minechat.core.model.generation.*
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.test.*
import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.DynamicTest
import org.junit.jupiter.api.TestFactory
import java.io.File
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
}

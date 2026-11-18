package com.mine.minechat.feature.creation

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

    @TestFactory fun isolatedGeneration() = ImageCreationMode.entries.flatMap { mode ->
        listOf("success", "deleted", "network failure", "publication failure").map { scenario ->
            DynamicTest.dynamicTest("$mode $scenario") {
                val dispatcher = StandardTestDispatcher()
                Dispatchers.setMain(dispatcher)
                try { runTest(dispatcher) { verify(mode, scenario) } } finally { Dispatchers.resetMain() }
            }
        }
    }

    @TestFactory fun allAdvancedProfilesPublishThroughLibrary() = AdvancedImageProtocol.entries.map { protocol -> DynamicTest.dynamicTest(protocol.name) {
        val dispatcher = StandardTestDispatcher(); Dispatchers.setMain(dispatcher)
        try { runTest(dispatcher) { verify(ImageCreationMode.ADVANCED, "success", protocol) } } finally { Dispatchers.resetMain() }
    } }

    private suspend fun TestScope.verify(mode: ImageCreationMode, scenario: String, protocol: AdvancedImageProtocol = AdvancedImageProtocol.GEMINI) {
        val model = ModelInfo("simple", "wire", "same name", "open", type = ModelType.IMAGE)
        val advanced = AdvancedImageProfile("profile", "same name", "https://image.test/v1beta", "wire", protocol = protocol)
        val models = stub<ModelRepository> { method, args -> when (method) {
            "getModels" -> flowOf(listOf(model, model.copy(id = "chat", type = ModelType.CHAT)))
            "getById" -> model.takeIf { args.first() == it.id }; else -> error(method)
        } }
        val profiles = stub<AdvancedImageProfileRepository> { method, args -> when (method) {
            "getProfiles" -> flowOf(listOf(advanced)); "access" -> AdvancedImageAccess(advanced, "private-key").takeIf { args.first() == advanced.id }; else -> error(method)
        } }
        val providers = stub<ProviderRepository> { method, args -> check(method == "getById")
            check(args.first() == "open"); Provider("open", "o", ProviderType.OpenAI)
        }
        val calls = mutableListOf<ImageCreationMode>()
        val release = CompletableDeferred<Unit>()
        suspend fun request(source: ImageCreationMode) { calls.add(source); release.await(); check(scenario != "network failure") }
        val simpleTransport = object : ImageGenerationRepository {
            override suspend fun generate(provider: Provider, modelName: String, prompt: String): ByteArray {
                request(ImageCreationMode.SIMPLE); return byteArrayOf(1)
            }
        }
        val advancedTransport = object : AdvancedImageGenerationRepository {
            override suspend fun <T> consume(access: AdvancedImageAccess, prompt: String,
                aspectRatio: String, deliver: suspend (ImageBytes) -> T): T {
                assertEquals(protocol, access.profile.protocol); assertEquals("private-key", access.apiKey)
                request(ImageCreationMode.ADVANCED); return deliver(ImageBytes { it.write(1) })
            }
        }
        val images = MutableStateFlow(listOf(MediaImageEntry("old-gallery-image")))
        val media = stub<MediaRepository> { method, args -> when (method) {
            "images" -> images
            "publishCreation" -> { check(scenario != "publication failure")
                val source = args[1] as ImageCreationSource
                images.value += MediaImageEntry("work", creation = source); StoredMediaImage("work", File("unused"))
            }; else -> error(method)
        } }
        val vm = CreationLibraryViewModel(models, profiles, SimpleImageGenerationService(models, providers, simpleTransport),
            AdvancedImageGenerationService(profiles, advancedTransport), media)
        val subscription = backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { vm.state.collect() }
        try {
            runCurrent()
            assertEquals(listOf("simple" to "same name"), vm.state.value.simple)
            assertEquals(listOf("profile" to "same name"), vm.state.value.advanced)
            assertTrue(vm.state.value.works.isEmpty())
            val id = if (scenario == "deleted") "gone" else if (mode == ImageCreationMode.SIMPLE) model.id else advanced.id
            vm.generate(mode, id, "  cat  "); vm.generate(mode, id, "duplicate"); runCurrent()
            assertEquals(scenario != "deleted", vm.state.value.busy)
            release.complete(Unit); runCurrent()
            assertFalse(vm.state.value.busy); assertEquals(if (scenario == "deleted") emptyList() else listOf(mode), calls)
            val source = vm.state.value.works.singleOrNull()?.creation
            assertEquals(if (scenario == "success") ImageCreationSource(mode, id, ImageCreationOrigin.LIBRARY, "cat") else null, source)
            assertEquals(scenario == "success", vm.state.value.status == "作品已保存")
        } finally { subscription.cancel(); vm.viewModelScope.cancel(); runCurrent() }
    }
}

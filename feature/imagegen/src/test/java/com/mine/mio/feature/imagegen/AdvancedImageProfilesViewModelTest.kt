package com.mine.mio.feature.imagegen

import androidx.lifecycle.viewModelScope
import com.mine.mio.core.designsystem.component.AppSnackbarNotice
import com.mine.mio.core.designsystem.component.AppSnackbarType
import com.mine.mio.core.domain.generation.ImageConfigurationError
import com.mine.mio.core.domain.attachment.ImageBytes
import com.mine.mio.core.domain.generation.AdvancedImageGenerationService
import com.mine.mio.core.domain.repository.*
import com.mine.mio.core.model.generation.*
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.test.*
import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.DynamicTest
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.TestFactory

@OptIn(ExperimentalCoroutinesApi::class)
class AdvancedImageProfilesViewModelTest {
    private class MemoryProfiles : AdvancedImageProfileRepository {
        private val access = mutableMapOf<String, AdvancedImageAccess>()
        override val profiles = MutableStateFlow(emptyList<AdvancedImageProfile>())
        override suspend fun access(id: String) = access[id]
        override suspend fun save(profile: AdvancedImageProfile, apiKey: String) {
            access[profile.id] = AdvancedImageAccess(profile, apiKey); profiles.value = access.values.map { it.profile }
        }
        override suspend fun delete(id: String) { access.remove(id); profiles.value = access.values.map { it.profile } }
    }

    @Test fun orderedChoicesCoverEveryProtocolExactlyOnce() {
        assertEquals(listOf("OPENAI_IMAGES", "GEMINI", "ARK_SEEDREAM", "DASHSCOPE_QWEN_IMAGE", "COMFYUI"), ImageProfileTemplate.entries.map { it.protocol.name })
        for (protocol in AdvancedImageProtocol.entries) {
            val template = ImageProfileTemplate.forProtocol(protocol); assertTrue(if (protocol == AdvancedImageProtocol.COMFYUI) template.addressExample.isEmpty() else template.addressExample.startsWith("https://"))
            assertTrue("1:1" in protocol.formats); assertNotEquals("", template.hint)
        }
    }

    @Test fun templatePathsMatchTheProviderEndpoints() {
        assertEquals(
            mapOf(
                AdvancedImageProtocol.OPENAI_IMAGES to "/images/generations",
                AdvancedImageProtocol.GEMINI to "/models/{model}:generateContent",
                AdvancedImageProtocol.ARK_SEEDREAM to "/images/generations",
                AdvancedImageProtocol.COMFYUI to "/prompt",
                AdvancedImageProtocol.DASHSCOPE_QWEN_IMAGE to "/services/aigc/multimodal-generation/generation",
            ),
            ImageProfileTemplate.entries.associate { it.protocol to it.requestPath },
        )
    }

    @Test
    fun httpFailureIsRedAndSaveIsGreen() = runTest {
        Dispatchers.setMain(StandardTestDispatcher(testScheduler))
        val records = MemoryProfiles()
        val failingNetwork = object : AdvancedImageGenerationRepository {
            override suspend fun <T> consume(
                access: AdvancedImageAccess,
                prompt: String,
                aspectRatio: String,
                deliver: suspend (ImageBytes) -> T,
            ): T = throw ImageConfigurationError("HTTP 404")
        }
        val vm = AdvancedImageProfilesViewModel(records, AdvancedImageGenerationService(records, failingNetwork))
        val protocol = AdvancedImageProtocol.DASHSCOPE_QWEN_IMAGE
        try {
            val test = async(start = CoroutineStart.UNDISPATCHED) { vm.events.first() }
            vm.testDraft(protocol, "profile", "千问", "https://image.test", protocol.defaultPath, "key", "model", "1:1")
            assertEquals(AppSnackbarNotice("HTTP 404", AppSnackbarType.Error), test.await())

            val save = async(start = CoroutineStart.UNDISPATCHED) { vm.events.first() }
            vm.save(protocol, "profile", "千问", "https://image.test", "key", "model", "1:1") {}
            assertEquals(AppSnackbarNotice("已保存", AppSnackbarType.Success), save.await())
        } finally {
            vm.viewModelScope.cancel()
            Dispatchers.resetMain()
        }
    }

    @TestFactory fun newCancelEditAndDelete() = AdvancedImageProtocol.entries.map { protocol -> DynamicTest.dynamicTest(protocol.name) {
        val dispatcher = StandardTestDispatcher(); Dispatchers.setMain(dispatcher)
        try { runTest(dispatcher) {
            val records = MemoryProfiles()
            val noNetwork = object : AdvancedImageGenerationRepository {
                override suspend fun <T> consume(access: AdvancedImageAccess, prompt: String, aspectRatio: String,
                    deliver: suspend (ImageBytes) -> T): T = error("editing cannot generate")
            }
            val vm = AdvancedImageProfilesViewModel(records, AdvancedImageGenerationService(records, noNetwork))
            try {
                vm.openTemplates(); assertTrue(vm.choosingTemplate.value); vm.closeTemplates()
                vm.selectTemplate(protocol) { error("dismissed sheet") }; assertNull(vm.access("a"))
                var selected: String? = null
                vm.openTemplates()
                vm.selectTemplate(protocol) { id ->
                    assertEquals(id, records.profiles.value.single().id)
                    selected = id
                }
                vm.selectTemplate(protocol) { error("duplicate navigation") }
                runCurrent()
                val created = requireNotNull(vm.access(requireNotNull(selected)))
                assertEquals(protocol, created.profile.protocol)
                assertEquals("", created.apiKey)
                if (protocol == AdvancedImageProtocol.OPENAI_IMAGES) assertEquals("OpenAI", created.profile.name)
                if (protocol == AdvancedImageProtocol.DASHSCOPE_QWEN_IMAGE) assertEquals("阿里云", created.profile.name)
                if (protocol == AdvancedImageProtocol.ARK_SEEDREAM) assertEquals("火山方舟", created.profile.name)
                assertEquals(ImageProfileTemplate.forProtocol(protocol).requestPath, created.profile.path)
                assertFalse(vm.choosingTemplate.value)
                vm.delete(created.profile.id) {}
                runCurrent()
                if (protocol == AdvancedImageProtocol.COMFYUI) {
                    val graph = com.mine.mio.core.comfy.WorkflowImport.read("""{"i":{"class_type":"SaveImage","inputs":{}}}""")
                    vm.saveComfy("comfy","同名","http://image.lan:8188/","image-key",graph) {}
                    runCurrent()
                    val comfy = requireNotNull(vm.access("comfy"))
                    assertEquals(protocol,comfy.profile.protocol)
                    assertEquals(graph,comfy.profile.workflow)
                    assertEquals("http://image.lan:8188",comfy.profile.baseUrl)
                    assertEquals("image-key",comfy.apiKey)
                    vm.delete("comfy") {}
                    runCurrent()
                }
                var saves = 0
                for (id in listOf("a", "b")) {
                    vm.save(protocol, id, "same", "https://image.test/", "key-$id", "same", "1:1") { saves++ }; runCurrent()
                }
                val edit = ImageProfileEditRoute("a"); val existing = vm.access(edit.id)!!
                vm.save(existing.profile.protocol, edit.id, "renamed", existing.profile.baseUrl, "changed", "new-wire", "1:1") { saves++ }; runCurrent()
                assertEquals(protocol, vm.access("a")!!.profile.protocol); assertEquals(3, saves)
                assertEquals("key-b", vm.access("b")!!.apiKey); assertEquals("same", vm.access("b")!!.profile.wireId)
                vm.delete("a") {}; runCurrent(); assertNull(vm.access("a")); assertEquals(listOf("b"), records.profiles.value.map { it.id })
            } finally { vm.viewModelScope.cancel() }
        } } finally { Dispatchers.resetMain() }
    } }

    @Test
    fun profilesFlowFailureFallsBackToEmptyAndEmitsErrorEvent() = runTest {
        Dispatchers.setMain(UnconfinedTestDispatcher(testScheduler))
        val failingRepo = object : AdvancedImageProfileRepository {
            override val profiles: Flow<List<AdvancedImageProfile>> = flow { throw IllegalStateException("image 500") }
            override suspend fun access(id: String): AdvancedImageAccess? = null
            override suspend fun save(profile: AdvancedImageProfile, apiKey: String) = Unit
            override suspend fun delete(id: String) = Unit
        }
        val noNetwork = object : AdvancedImageGenerationRepository {
            override suspend fun <T> consume(
                access: AdvancedImageAccess,
                prompt: String,
                aspectRatio: String,
                deliver: suspend (ImageBytes) -> T,
            ): T = error("unused")
        }
        val vm = AdvancedImageProfilesViewModel(failingRepo, AdvancedImageGenerationService(failingRepo, noNetwork))
        try {
            val notices = mutableListOf<AppSnackbarNotice>()
            val eventJob = backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { vm.events.toList(notices) }
            val listJob = backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { vm.profiles.toList(mutableListOf()) }
            assertEquals(emptyList<AdvancedImageProfile>(), vm.profiles.value)
            assertEquals(listOf(AppSnackbarNotice("image 500", AppSnackbarType.Error)), notices)
            eventJob.cancel()
            listJob.cancel()
        } finally {
            vm.viewModelScope.cancel()
            Dispatchers.resetMain()
        }
    }
}

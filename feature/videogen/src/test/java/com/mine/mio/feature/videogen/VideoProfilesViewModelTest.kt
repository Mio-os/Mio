package com.mine.mio.feature.videogen

import androidx.lifecycle.viewModelScope
import com.mine.mio.core.domain.repository.*
import com.mine.mio.core.model.generation.*
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.test.*
import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test

@OptIn(ExperimentalCoroutinesApi::class)
class VideoProfilesViewModelTest {
    @Test fun pickerCancelSaveEditAndDelete() {
        val dispatcher = StandardTestDispatcher()
        Dispatchers.setMain(dispatcher)
        try {
            runTest(dispatcher) {
                val rows = mutableMapOf<String, VideoAccess>()
                val repo = object : VideoProfileRepository {
                    override val profiles = MutableStateFlow(emptyList<VideoProfile>())
                    override suspend fun access(id: String) = rows[id]
                    override suspend fun save(profile: VideoProfile, apiKey: String) {
                        rows[profile.id] = VideoAccess(profile, apiKey)
                        profiles.value = rows.values.map { it.profile }
                    }
                    override suspend fun delete(id: String) { rows.remove(id); profiles.value = rows.values.map { it.profile } }
                }
                val vm = VideoProfilesViewModel(repo)
                try {
                    assertEquals(listOf(VideoProtocol.SEEDANCE, VideoProtocol.HAPPYHORSE, VideoProtocol.COMFYUI), VideoProfileTemplate.entries.map { it.protocol })
                    vm.openTemplates()
                    vm.closeTemplates()
                    var opens = 0
                    vm.selectTemplate(VideoProtocol.SEEDANCE) { opens++ }
                    for (template in VideoProfileTemplate.entries) {
                        vm.openTemplates()
                        repeat(2) {
                            vm.selectTemplate(template.protocol) { id ->
                                val created = rows.getValue(id)
                                assertEquals(template.protocol, created.profile.protocol)
                                assertEquals(template.initialName, created.profile.name)
                                assertEquals(template.addressExample, created.profile.baseUrl)
                                assertEquals("", created.apiKey)
                                opens++
                            }
                        }
                        runCurrent()
                        vm.delete(rows.keys.single()) {}
                        runCurrent()
                    }
                    assertEquals(VideoProfileTemplate.entries.size, opens)
                    fun save(url: String, key: String) {
                        vm.save(VideoProtocol.SEEDANCE, VideoForm("id", "方舟", url, key, "ep-own", "9:16", 5, "720p")) {}
                        runCurrent()
                    }
                    val comfyGraph = com.mine.mio.core.comfy.WorkflowImport.read("""{"v":{"class_type":"SaveVideo","inputs":{}}}""")
                    vm.saveComfy("comfy","同名","http://video.lan:8188/","video-key",comfyGraph) {}
                    runCurrent()
                    val comfy = requireNotNull(vm.access("comfy"))
                    assertEquals(VideoProtocol.COMFYUI,comfy.profile.protocol)
                    assertEquals(comfyGraph,comfy.profile.workflow)
                    assertEquals("http://video.lan:8188",comfy.profile.baseUrl)
                    assertEquals("video-key",comfy.apiKey)
                    vm.delete("comfy") {}
                    runCurrent()
                    val base = "https://ark.cn-beijing.volces.com/api/v3"
                    save("$base/contents/generations/tasks", "k")
                    assertTrue(rows.isEmpty())
                    save("$base/", "private")
                    assertEquals(base, vm.access("id")!!.profile.baseUrl)
                    save(base, "rotated")
                    assertEquals("rotated", vm.access("id")!!.apiKey)
                    val aliyun = VideoProfileTemplate.forProtocol(VideoProtocol.HAPPYHORSE)
                    assertEquals("阿里云", aliyun.title)
                    assertEquals(aliyun.title, aliyun.initialName)
                    assertEquals("https://dashscope.aliyuncs.com/api/v1", aliyun.addressExample)
                    vm.save(aliyun.protocol, VideoForm("ali", aliyun.initialName, "https://custom.example/", "other",
                        "happyhorse-1.1-t2v", "4:3", 3, "480P")) {}
                    runCurrent()
                    assertEquals("https://custom.example", vm.access("ali")!!.profile.baseUrl)
                    assertEquals(aliyun.protocol, vm.access("ali")!!.profile.protocol)
                    vm.delete("ali") {}
                    runCurrent()
                    vm.delete("id") {}
                    runCurrent()
                    assertTrue(rows.isEmpty())
                } finally {
                    vm.viewModelScope.cancel()
                }
            }
        } finally {
            Dispatchers.resetMain()
        }
    }

    @Test
    fun `perform保存异常保留非空报错文案仅空消息回落通用文案`() {
        val dispatcher = StandardTestDispatcher()
        Dispatchers.setMain(dispatcher)
        try {
            runTest(dispatcher) {
                var saveError: Throwable? = null
                val repo = object : VideoProfileRepository {
                    override val profiles = MutableStateFlow(emptyList<VideoProfile>())
                    override suspend fun access(id: String): VideoAccess? = null
                    override suspend fun save(profile: VideoProfile, apiKey: String) {
                        saveError?.let { throw it }
                    }
                    override suspend fun delete(id: String) = Unit
                }
                val vm = VideoProfilesViewModel(repo)
                try {
                    val notices = mutableListOf<com.mine.mio.core.designsystem.component.AppSnackbarNotice>()
                    val collectJob = backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) {
                        vm.events.collect { notices += it }
                    }
                    val form = VideoForm("v1", "方舟", "https://ark.cn-beijing.volces.com/api/v3", "k", "ep-1", "9:16", 5, "720p")

                    // 反例：非空异常消息必须透传
                    saveError = IllegalStateException("Base URL 格式无效：必须是以 http:// 或 https:// 开头的完整地址")
                    vm.save(VideoProtocol.SEEDANCE, form) {}
                    runCurrent()
                    assertEquals(
                        "配置操作失败：Base URL 格式无效：必须是以 http:// 或 https:// 开头的完整地址",
                        vm.status.value,
                    )
                    assertEquals(
                        com.mine.mio.core.designsystem.component.AppSnackbarType.Error,
                        notices.last().type,
                    )
                    assertEquals(vm.status.value, notices.last().message)

                    // 边界：null 或空白消息才回退「配置操作失败，请重试」
                    saveError = RuntimeException("  ")
                    vm.save(VideoProtocol.SEEDANCE, form) {}
                    runCurrent()
                    assertEquals("配置操作失败，请重试", vm.status.value)
                    assertEquals("配置操作失败，请重试", notices.last().message)

                    saveError = RuntimeException()
                    vm.save(VideoProtocol.SEEDANCE, form) {}
                    runCurrent()
                    assertEquals("配置操作失败，请重试", vm.status.value)
                    assertEquals("配置操作失败，请重试", notices.last().message)
                    collectJob.cancel()
                } finally {
                    vm.viewModelScope.cancel()
                }
            }
        } finally {
            Dispatchers.resetMain()
        }
    }

    @Test
    fun `profiles上游流异常回落空表并发射错误提示`() {
        val dispatcher = UnconfinedTestDispatcher()
        Dispatchers.setMain(dispatcher)
        try {
            runTest(dispatcher) {
                val failingRepo = object : VideoProfileRepository {
                    override val profiles: Flow<List<VideoProfile>> = flow { throw IllegalStateException("video 500") }
                    override suspend fun access(id: String): VideoAccess? = null
                    override suspend fun save(profile: VideoProfile, apiKey: String) = Unit
                    override suspend fun delete(id: String) = Unit
                }
                val vm = VideoProfilesViewModel(failingRepo)
                try {
                    val notices = mutableListOf<com.mine.mio.core.designsystem.component.AppSnackbarNotice>()
                    val eventJob = backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { vm.events.toList(notices) }
                    val listJob = backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { vm.profiles.toList(mutableListOf()) }
                    assertEquals(emptyList<VideoProfile>(), vm.profiles.value)
                    assertEquals(
                        listOf(
                            com.mine.mio.core.designsystem.component.AppSnackbarNotice(
                                "video 500",
                                com.mine.mio.core.designsystem.component.AppSnackbarType.Error,
                            ),
                        ),
                        notices,
                    )
                    eventJob.cancel()
                    listJob.cancel()
                } finally {
                    vm.viewModelScope.cancel()
                }
            }
        } finally {
            Dispatchers.resetMain()
        }
    }
}

package com.mine.minechat.feature.videogen

import com.mine.minechat.core.domain.repository.*
import com.mine.minechat.core.model.generation.*
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.*
import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test

@OptIn(ExperimentalCoroutinesApi::class)
class VideoProfilesViewModelTest {
    @Test fun pickerCancelSaveEditAndDelete() = runTest {
        Dispatchers.setMain(StandardTestDispatcher(testScheduler))
        try {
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
            val comfyGraph = com.mine.minechat.core.comfy.WorkflowImport.read("""{"v":{"class_type":"SaveVideo","inputs":{}}}""")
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
        } finally { Dispatchers.resetMain() }
    }
}

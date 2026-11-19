package com.mine.minechat.feature.creation

import androidx.lifecycle.SavedStateHandle
import com.mine.minechat.core.domain.generation.*
import com.mine.minechat.core.domain.repository.VideoProfileRepository
import com.mine.minechat.core.model.generation.VideoProfile
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.test.*
import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test

@OptIn(ExperimentalCoroutinesApi::class)
class VideoCreationModelTest {
    @Test fun videoDraftAndSourceSurviveRecreationAndEachClickGetsOneOperation() = runTest {
        Dispatchers.setMain(StandardTestDispatcher(testScheduler))
        try {
            val calls = mutableListOf<List<String>>()
            val profiles = object : VideoProfileRepository {
                override val profiles = flowOf(listOf(VideoProfile("video", "测试", wireId = "ep-test")))
                override suspend fun access(id: String) = null
                override suspend fun save(profile: VideoProfile, apiKey: String) = Unit
                override suspend fun delete(id: String) = Unit
            }
            val service = object : VideoGenerationService {
                override val tasks = flowOf(emptyList<VideoTask>())
                override fun observe(id: String) = flowOf(null)
                override suspend fun find(id: String, owner: String) = null
                override suspend fun removeWork(id: String) = Unit
                override suspend fun stopTracking(id: String) = Unit
                override suspend fun resume(id: String) = Unit
                override fun file(task: VideoTask) = null
                override suspend fun submit(profileId: String, prompt: String, owner: String, operation: String): VideoTask {
                    calls += listOf(profileId, prompt, owner, operation)
                    return VideoTask(operation, owner, prompt, profileId, VideoPhase.PENDING, "", 0, 0)
                }
            }
            val saved = SavedStateHandle(mapOf("creation.prompt" to "图片草稿", "creation.sourceId" to "image"))
            val first = VideoCreationModel(service, profiles, saved)
            assertEquals("", first.source.value)
            first.edit("海浪")
            first.select("video")
            val restored = VideoCreationModel(service, profiles, saved)
            restored.submit()
            restored.submit()
            restored.select("another")
            runCurrent()
            assertEquals(listOf("video", "海浪", "library"), calls.single().take(3))
            restored.select("video")
            restored.submit()
            runCurrent()
            assertEquals(2, calls.map { it.last() }.distinct().size)
            assertEquals("图片草稿", saved.get<String>("creation.prompt"))
        } finally { Dispatchers.resetMain() }
    }
}

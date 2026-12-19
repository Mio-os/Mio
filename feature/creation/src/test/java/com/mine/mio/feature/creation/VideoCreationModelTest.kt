package com.mine.mio.feature.creation

import androidx.lifecycle.SavedStateHandle
import com.mine.mio.core.domain.generation.*
import com.mine.mio.core.domain.repository.VideoProfileRepository
import com.mine.mio.core.model.generation.VideoProfile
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
            val profiles = fakeProfiles()
            val service = fakeService(
                tasks = flowOf(emptyList()),
                onSubmit = { profileId, prompt, owner, operation ->
                    calls += listOf(profileId, prompt, owner, operation)
                    VideoTask(operation, owner, prompt, profileId, VideoPhase.PENDING, "", 0, 0)
                },
            )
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

    @Test fun libraryVideoFailureSurfacesProviderErrorAndAutoRemovesDeadTask() = runTest {
        Dispatchers.setMain(StandardTestDispatcher(testScheduler))
        try {
            val tasks = MutableStateFlow<List<VideoTask>>(emptyList())
            val removed = mutableListOf<String>()
            val service = fakeService(
                tasks = tasks,
                onSubmit = { profileId, prompt, owner, operation ->
                    VideoTask(operation, owner, prompt, profileId, VideoPhase.PENDING, "", 1L, 0).also {
                        tasks.value = listOf(it)
                    }
                },
                onRemove = { id ->
                    removed += id
                    tasks.value = tasks.value.filterNot { it.id == id }
                },
            )
            val vm = VideoCreationModel(service, fakeProfiles(), SavedStateHandle())
            vm.select("video")
            vm.edit("海浪")
            vm.submit()
            runCurrent()

            assertTrue(vm.busy.value)
            assertEquals(CreationFeedback.Progress("待提交"), vm.feedback.value)

            val taskId = tasks.value.single().id
            tasks.value = listOf(tasks.value.single().copy(phase = VideoPhase.RUNNING))
            runCurrent()
            assertTrue(vm.busy.value)
            assertEquals(CreationFeedback.Progress("生成中"), vm.feedback.value)

            tasks.value = listOf(tasks.value.single().copy(
                phase = VideoPhase.FAILED,
                detail = "DataInspectionFailed：内容未通过安全审核",
            ))
            runCurrent()

            assertFalse(vm.busy.value)
            assertEquals(CreationFeedback.Failure("DataInspectionFailed：内容未通过安全审核"), vm.feedback.value)
            assertEquals(listOf(taskId), removed)
            assertTrue(tasks.value.isEmpty())
        } finally { Dispatchers.resetMain() }
    }

    @Test fun libraryVideoCompletionShowsSavedFeedbackAndClearsBusy() = runTest {
        Dispatchers.setMain(StandardTestDispatcher(testScheduler))
        try {
            val tasks = MutableStateFlow<List<VideoTask>>(emptyList())
            val service = fakeService(
                tasks = tasks,
                onSubmit = { profileId, prompt, owner, operation ->
                    VideoTask(operation, owner, prompt, profileId, VideoPhase.PENDING, "", 1L, 0).also {
                        tasks.value = listOf(it)
                    }
                },
            )
            val vm = VideoCreationModel(service, fakeProfiles(), SavedStateHandle())
            vm.select("video")
            vm.edit("落日")
            vm.submit()
            runCurrent()

            assertTrue(vm.busy.value)
            tasks.value = listOf(tasks.value.single().copy(phase = VideoPhase.DONE, durationMs = 5000))
            runCurrent()

            assertFalse(vm.busy.value)
            assertEquals(CreationFeedback.Saved, vm.feedback.value)
        } finally { Dispatchers.resetMain() }
    }

    @Test fun autoCleanupFailureDoesNotCrashAndOrphanedTrackedTaskClearsSavedKey() = runTest {
        Dispatchers.setMain(StandardTestDispatcher(testScheduler))
        try {
            val tasks = MutableStateFlow<List<VideoTask>>(emptyList())
            val saved = SavedStateHandle(mapOf("video.activeTask" to "orphan-1"))
            val service = fakeService(
                tasks = tasks,
                onSubmit = { profileId, prompt, owner, operation ->
                    VideoTask(operation, owner, prompt, profileId, VideoPhase.PENDING, "", 1L, 0)
                },
                onRemove = { throw java.io.IOException("remove 500") },
            )
            val vm = VideoCreationModel(service, fakeProfiles(), saved)
            runCurrent()

            assertNull(saved.get<String>("video.activeTask"), "孤儿任务消失后必须清理 SavedStateHandle 键")
            assertFalse(vm.busy.value)

            // 失败任务自动清理抛异常时不得崩溃应用
            tasks.value = listOf(
                VideoTask("dead-1", "library", "海浪", "video", VideoPhase.FAILED, "生成失败", 2L, 0),
            )
            runCurrent()
            assertFalse(vm.busy.value)
            assertEquals(CreationFeedback.Failure("生成失败"), vm.feedback.value)
        } finally { Dispatchers.resetMain() }
    }

    @Test fun safeVideoTasksFlowCatchesUpstreamFailureAndPreservesNormalEmissions() = runTest {
        val sample = listOf(VideoTask("t1", "library", "海浪", "video", VideoPhase.DONE, "", 1L, 0))
        assertEquals(sample, safeVideoTasksFlow(flowOf(sample)).first())

        val failing: Flow<List<VideoTask>> = flow { throw java.io.IOException("stream dropped") }
        assertEquals(emptyList<VideoTask>(), safeVideoTasksFlow(failing).first())
    }

    private fun fakeProfiles() = object : VideoProfileRepository {
        override val profiles = flowOf(listOf(VideoProfile("video", "测试", wireId = "ep-test")))
        override suspend fun access(id: String) = null
        override suspend fun save(profile: VideoProfile, apiKey: String) = Unit
        override suspend fun delete(id: String) = Unit
    }

    private fun fakeService(
        tasks: Flow<List<VideoTask>>,
        onSubmit: (String, String, String, String) -> VideoTask,
        onRemove: (String) -> Unit = {},
    ) = object : VideoGenerationService {
        override val tasks = tasks
        override fun observe(id: String) = flowOf(null)
        override suspend fun find(id: String, owner: String) = null
        override suspend fun removeWork(id: String) = onRemove(id)
        override suspend fun stopTracking(id: String) = Unit
        override suspend fun resume(id: String) = Unit
        override fun file(task: VideoTask) = null
        override suspend fun submit(profileId: String, prompt: String, owner: String, operation: String) =
            onSubmit(profileId, prompt, owner, operation)
    }
}

package com.mine.mio.feature.automation

import com.mine.mio.core.designsystem.component.AppSnackbarType
import com.mine.mio.core.domain.repository.AdvancedImageAccess
import com.mine.mio.core.domain.repository.AdvancedImageProfileRepository
import com.mine.mio.core.domain.repository.AutomationCreateResult
import com.mine.mio.core.domain.repository.AutomationRepository
import com.mine.mio.core.domain.repository.AutomationScopeResult
import com.mine.mio.core.domain.repository.KnowledgeBaseRepository
import com.mine.mio.core.domain.repository.ModelRepository
import com.mine.mio.core.domain.repository.PresetRepository
import com.mine.mio.core.domain.repository.RegexGroupRepository
import com.mine.mio.core.domain.repository.VideoAccess
import com.mine.mio.core.domain.repository.VideoProfileRepository
import com.mine.mio.core.domain.repository.ContainerRepository
import com.mine.mio.core.model.AgentConfigBaseline
import com.mine.mio.core.model.AgentConfigOverrides
import com.mine.mio.core.model.AutomationTarget
import com.mine.mio.core.model.AutomationTask
import com.mine.mio.core.model.AutomationTrigger
import com.mine.mio.core.model.KnowledgeBase
import com.mine.mio.core.model.ModelInfo
import com.mine.mio.core.model.RegexGroup
import com.mine.mio.core.model.SessionConfig
import com.mine.mio.core.model.TavernPreset
import com.mine.mio.core.model.Container
import com.mine.mio.core.model.generation.AdvancedImageProfile
import com.mine.mio.core.model.generation.VideoProfile
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotEquals
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import java.io.IOException
import kotlin.reflect.KProperty1

@OptIn(ExperimentalCoroutinesApi::class)
class AutomationHardeningTest {

    private val dispatcher = StandardTestDispatcher()

    @BeforeEach
    fun setUp() = Dispatchers.setMain(dispatcher)

    @AfterEach
    fun tearDown() = Dispatchers.resetMain()

    @Test
    fun `列表复制删除失败与流异常不崩溃且反馈错误`() = runTest(dispatcher) {
        val failingRepo = object : AutomationRepository by AutomationViewModelTest.Repo() {
            override val tasks: Flow<List<AutomationTask>> = flow { throw IOException("tasks boom") }
            override suspend fun copyTask(id: String, title: String) {
                throw IOException("copy 500")
            }

            override suspend fun delete(id: String) {
                throw IOException("delete 500")
            }
        }
        val vm = AutomationViewModel(failingRepo, FakeAutomationSessions())
        val job = launch { vm.loaded.collect {} }
        advanceUntilIdle()
        assertTrue(vm.loaded.value)
        assertEquals(emptyList<AutomationTask>(), vm.tasks.value)
        assertEquals(AppSnackbarType.Error, vm.message.value?.type)
        assertTrue(vm.message.value!!.message.contains("tasks boom"))

        vm.consumeMessage()
        vm.copyTask("t1", "副本")
        advanceUntilIdle()
        assertEquals(AppSnackbarType.Error, vm.message.value?.type)
        assertTrue(vm.message.value!!.message.contains("copy 500"))

        vm.consumeMessage()
        vm.delete(testTask("t1"))
        advanceUntilIdle()
        assertEquals(AppSnackbarType.Error, vm.message.value?.type)
        assertTrue(vm.message.value!!.message.contains("delete 500"))
        job.cancel()
    }

    @Test
    fun `草稿保存异常复位saving并上报错误且基线流异常不崩溃`() = runTest(dispatcher) {
        val repo = object : AutomationRepository by AutomationViewModelTest.Repo() {
            override fun observeConfigBase(anchorType: String, anchorId: String): Flow<AgentConfigBaseline?> =
                flow { throw IOException("baseline 502") }

            override suspend fun createWithBindings(
                task: AutomationTask,
                overrides: AgentConfigOverrides,
                sessionAssistantId: String?,
            ): AutomationCreateResult = throw IOException("create 500")
        }
        val vm = AutomationEditorViewModel(
            repo,
            FakeAssistantRepo(),
            FakeModelRepo(),
            FakePresetRepo(),
            FakeAutomationSessions(),
        )
        vm.initializeDraft(null)
        vm.draftName = "每日摘要"
        vm.draftExecutionSelected = true
        vm.draftTriggers = formStateOf(listOf(AutomationTrigger.Rounds(3)))
        vm.setScope(AutomationTarget.All)
        advanceUntilIdle()

        var reportedError: Int? = null
        var saved = false
        vm.saveDraft(onError = { reportedError = it }, onSaved = { saved = true })
        advanceUntilIdle()

        assertFalse(saved)
        assertFalse(vm.saving, "保存异常后 saving 必须复位")
        assertEquals(R.string.automation_save_failed, reportedError)
    }

    @Test
    fun `详情setScope网络错误不伪装为MISSING_TASK且update失败弹出提示`() = runTest(dispatcher) {
        val base = AutomationViewModelTest.Repo().apply {
            store.value = listOf(testTask("t1"))
        }
        val repo = object : AutomationRepository by base {
            override suspend fun setScope(id: String, target: AutomationTarget): AutomationScopeResult =
                throw IOException("scope timeout")

            override suspend fun updateTask(id: String, change: (AutomationTask) -> AutomationTask) {
                throw IOException("update 503")
            }
        }
        val vm = AutomationTaskViewModel(
            repo,
            FakeAssistantRepo(),
            FakeModelRepo(),
            FakePresetRepo(),
            FakeAutomationSessions(),
        )
        vm.load("t1")
        val job = launch { vm.task.collect {} }
        advanceUntilIdle()

        // 1) Picker 路径：setScope 网络异常不得被吞成 MISSING_TASK 误报规则不存在
        val picker = AutomationScopePickerViewModel(FakeAssistantRepo(), FakeAutomationSessions())
        picker.submit { vm.setScope(AutomationTarget.Session("s1")) }
        assertNotEquals(R.string.automation_task_missing, picker.feedback.error)
        assertEquals(R.string.automation_scope_update_failed, picker.feedback.error)
        assertFalse(picker.feedback.saving)

        // 2) 全局范围切换与字段更新：均不崩溃且弹出错误反馈
        vm.setGlobalScope()
        advanceUntilIdle()
        assertEquals(AppSnackbarType.Error, vm.message.value?.type)
        assertTrue(vm.message.value!!.message.contains("scope timeout"))

        vm.consumeMessage()
        vm.setTitle("新标题")
        advanceUntilIdle()
        assertEquals(AppSnackbarType.Error, vm.message.value?.type)
        assertTrue(vm.message.value!!.message.contains("update 503"))
        job.cancel()
    }

    @Test
    fun `绑定页全部辅流失败不锁死combine且write失败弹出提示`() = runTest(dispatcher) {
        val base = AutomationViewModelTest.Repo().apply {
            store.value = listOf(testTask("t1"))
        }
        val repo = object : AutomationRepository by base {
            override suspend fun updateBinding(
                id: String,
                field: KProperty1<SessionConfig, *>,
                transform: ((SessionConfig) -> SessionConfig)?,
            ) {
                throw IOException("binding 500")
            }
        }
        val failingPresets = object : PresetRepository {
            override val presets: Flow<List<TavernPreset>> = flow { throw IOException("presets fail") }
            override suspend fun getById(id: String): TavernPreset? = null
            override suspend fun upsert(preset: TavernPreset) = Unit
            override suspend fun delete(id: String) = Unit
        }
        val failingRegex = object : RegexGroupRepository {
            override val groupsWithCount: Flow<List<RegexGroup>> = flow { throw IOException("regex fail") }
            override suspend fun getById(id: String): RegexGroup? = null
            override suspend fun create(name: String): String = ""
            override suspend fun rename(id: String, name: String) = Unit
            override suspend fun delete(id: String) = Unit
        }
        val failingKnowledge = object : KnowledgeBaseRepository {
            override val knowledgeBases: Flow<List<KnowledgeBase>> = flow { throw IOException("kb fail") }
            override suspend fun getById(id: String): KnowledgeBase? = null
            override suspend fun upsert(knowledgeBase: KnowledgeBase) = Unit
            override suspend fun delete(id: String) = Unit
        }
        val failingModels = object : ModelRepository {
            override val models: Flow<List<ModelInfo>> = flow { throw IOException("models fail") }
            override fun modelsSnapshot(): List<ModelInfo> = emptyList()
            override suspend fun getById(id: String): ModelInfo? = null
            override suspend fun getByProvider(providerId: String): List<ModelInfo> = emptyList()
            override suspend fun upsert(model: ModelInfo) = Unit
            override suspend fun delete(id: String) = Unit
        }
        val failingContainers = object : ContainerRepository {
            override val containers: Flow<List<Container>> = flow { throw IOException("container fail") }
            override suspend fun getById(id: String): Container? = null
            override suspend fun create(name: String): Container = error("unused")
            override suspend fun rename(id: String, name: String) = Unit
            override suspend fun delete(id: String) = Unit
        }
        val failingVideos = object : VideoProfileRepository {
            override val profiles: Flow<List<VideoProfile>> = flow { throw IOException("video fail") }
            override suspend fun access(id: String): VideoAccess? = null
            override suspend fun save(profile: VideoProfile, apiKey: String) = Unit
            override suspend fun delete(id: String) = Unit
        }
        val failingAdvanced = object : AdvancedImageProfileRepository {
            override val profiles: Flow<List<AdvancedImageProfile>> = flow { throw IOException("adv fail") }
            override suspend fun access(id: String): AdvancedImageAccess? = null
            override suspend fun save(profile: AdvancedImageProfile, apiKey: String) = Unit
            override suspend fun delete(id: String) = Unit
        }

        val vm = AutomationBindingsViewModel(
            automation = repo,
            presets = failingPresets,
            regexes = failingRegex,
            sessions = FakeAutomationSessions(),
            knowledge = failingKnowledge,
            models = failingModels,
            workspaces = failingContainers,
            videos = failingVideos,
            advanced = failingAdvanced,
        )

        val state = vm.state("t1").first()
        assertNotNull(state.task)
        assertEquals("t1", state.task?.id)

        vm.write("t1", SessionConfig::presetId) { it.copy(presetId = "p1") }
        advanceUntilIdle()
        assertEquals(AppSnackbarType.Error, vm.message.value?.type)
        assertTrue(vm.message.value!!.message.contains("binding 500"))
    }
}

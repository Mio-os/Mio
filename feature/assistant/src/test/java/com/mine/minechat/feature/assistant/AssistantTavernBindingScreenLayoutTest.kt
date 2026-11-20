package com.mine.minechat.feature.assistant

import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.test.junit4.createComposeRule
import com.mine.minechat.core.designsystem.theme.MineChatTheme
import com.mine.minechat.core.domain.repository.WorldBookRepository
import com.mine.minechat.core.domain.repository.PresetRepository
import com.mine.minechat.core.model.TavernPreset
import com.mine.minechat.core.model.Assistant
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.launch
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.After
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

// Tavern 绑定子页 Compose 布局冒烟（Robolectric / JVM）：满载 / 空态两分支各钉一条。
@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class AssistantTavernBindingScreenLayoutTest {

    @get:Rule
    val compose = createComposeRule()

    @Before
    fun setUp() = Dispatchers.setMain(UnconfinedTestDispatcher())

    @After
    fun tearDown() = Dispatchers.resetMain()

    private fun content(seed: Assistant?) {
        val viewModel = AssistantTavernBindingViewModel(
            assistantRepo = LayoutAssistantRepository(listOfNotNull(seed)),
            presetRepo = LayoutPresetRepository(),
            worldBookRepo = LayoutWorldBookRepository(),
            regexRepo = LayoutRegexGroups,
        )
        seed?.let { viewModel.load(it.id) }
        compose.setContent {
            MineChatTheme {
                AssistantTavernBindingScreen(assistantId = "a1", viewModel = viewModel, onBack = {})
            }
        }
        compose.waitForIdle()
    }

    @Test
    fun closedUnboundPickerSkipsPresetCandidates() {
        val source = List(1024) { TavernPreset("p$it", "Preset $it") }
        var reads = 0
        val candidates = object : AbstractList<TavernPreset>() {
            override val size get() = source.size
            override fun get(index: Int): TavernPreset {
                reads++
                return source[index]
            }
        }
        val presets = object : PresetRepository by LayoutPresetRepository() {
            override val presets = flowOf(candidates)
        }
        val assistant = layoutAssistant().copy(presetId = "")
        val vm = AssistantTavernBindingViewModel(LayoutAssistantRepository(listOf(assistant)),
            presets, LayoutWorldBookRepository(), LayoutRegexGroups)
        val epoch = mutableIntStateOf(0)
        compose.setContent {
            MineChatTheme {
                val generation = epoch.intValue
                val onBack = remember(generation) { { check(generation >= 0) } }
                AssistantTavernBindingScreen(assistant.id, assistant, vm, onBack)
            }
        }
        compose.waitForIdle()
        assertEquals(1024, vm.presets.value.size)
        reads = 0
        repeat(64) {
            compose.runOnIdle { epoch.intValue++ }
            compose.waitForIdle()
        }
        assertEquals(0, reads)
    }

    @Test
    fun resourceChangesWithinAssistantKeepBookSubscription() = runTest {
        val assistant = layoutAssistant()
        val observed = mutableListOf<String>()
        val books = object : WorldBookRepository by LayoutWorldBookRepository() {
            override fun observePrivateForAssistant(assistantId: String) =
                flowOf(emptyList<com.mine.minechat.core.model.WorldBook>()).also { observed += assistantId }
        }
        val vm = AssistantTavernBindingViewModel(LayoutAssistantRepository(listOf(assistant)),
            LayoutPresetRepository(), books, LayoutRegexGroups)
        vm.load(assistant.id)
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { vm.worldBooks.collect {} }
        testScheduler.runCurrent()
        repeat(32) {
            vm.onWorkspaceSelect("workspace-$it")
            testScheduler.runCurrent()
        }
        assertEquals(listOf(assistant.id), observed)
    }

    @Test
    fun `资源绑定保留工具开关与已有预设`() = runTest {
        val initial = layoutAssistant().copy(localTools = listOf("image"), presetId = "preset")
        val repo = LayoutAssistantRepository(listOf(initial))
        val viewModel = AssistantTavernBindingViewModel(
            repo, LayoutPresetRepository(), LayoutWorldBookRepository(), LayoutRegexGroups,
        )
        viewModel.load(initial.id)
        viewModel.onImageModelSelect("image-model")
        viewModel.onKnowledgeBaseSelect("knowledge")
        viewModel.onWorkspaceSelect("workspace")
        assertEquals(
            initial.copy(imageModelId = "image-model", knowledgeBaseId = "knowledge", workenvId = "workspace"),
            repo.getById(initial.id),
        )
        viewModel.onImageModelSelect("")
        assertEquals("", repo.getById(initial.id)?.imageModelId)
        assertEquals("workspace", repo.getById(initial.id)?.workenvId)
    }

    // 满载（全未绑定）：四个选择气泡 + 无长按动作。
    @Test
    fun `Tavern绑定页能完成布局`() = content(layoutAssistant())

    // 空态：助手未到 ⇒ 注入模式走默认路线，气泡照常。
    @Test
    fun `Tavern绑定页空态能完成布局`() = content(null)
}
private object LayoutRegexGroups : com.mine.minechat.core.domain.repository.RegexGroupRepository {
    override val groupsWithCount = kotlinx.coroutines.flow.flowOf(emptyList<com.mine.minechat.core.model.RegexGroup>())
    override suspend fun getById(id: String): com.mine.minechat.core.model.RegexGroup? = null
    override suspend fun create(name: String): String = error("unused")
    override suspend fun rename(id: String, name: String) = Unit
    override suspend fun delete(id: String) = Unit
}

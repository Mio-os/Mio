package com.mine.minechat.feature.assistant

import androidx.compose.ui.test.junit4.createComposeRule
import com.mine.minechat.core.designsystem.theme.MineChatTheme
import com.mine.minechat.core.model.Assistant
import kotlinx.coroutines.Dispatchers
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

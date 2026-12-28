package com.mine.mio.feature.regex

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import com.mine.mio.core.designsystem.theme.MioTheme
import com.mine.mio.core.domain.repository.RegexRepository
import com.mine.mio.core.model.RegexScript
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

// 正则脚本编辑器 Compose 布局与交互防崩溃回归（Robolectric）。
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class RegexDetailScreenLayoutTest {

    @get:Rule
    val compose = createComposeRule()

    private class FakeRegexRepository(private val script: RegexScript? = null) : RegexRepository {
        val upserts = mutableListOf<RegexScript>()
        override val globalScripts: Flow<List<RegexScript>> = MutableStateFlow(emptyList())
        override fun observeByOwner(assistantId: String): Flow<List<RegexScript>> = MutableStateFlow(emptyList())
        override fun observeByGroup(groupId: String): Flow<List<RegexScript>> = MutableStateFlow(emptyList())
        override suspend fun getById(id: String): RegexScript? = script
        override suspend fun getByIds(ids: List<String>): List<RegexScript> = emptyList()
        override suspend fun getPrivateForAssistant(assistantId: String): List<RegexScript> = emptyList()
        override suspend fun upsert(script: RegexScript) {
            upserts += script
        }
        override suspend fun delete(id: String) = Unit
    }

    private fun screen(scriptId: String) {
        compose.setContent {
            MioTheme {
                RegexDetailScreen(
                    scriptId = scriptId,
                    viewModel = RegexDetailViewModel(FakeRegexRepository()),
                    onBack = {},
                )
            }
        }
        compose.waitForIdle()
    }

    // 新建模式（scriptId 空串）
    @Test
    fun `正则编辑器新建态能完成布局`() {
        screen("")
    }

    // 空态（脚本已被删）
    @Test
    fun `正则编辑器空态能完成布局`() {
        screen("r1")
    }

    @Test
    fun `非法正则保存留在本页展示内联报错且可点击放弃退出`() {
        val repo = FakeRegexRepository(RegexScript(id = "r1", name = "规则一", findRegex = "ok+"))
        val vm = RegexDetailViewModel(repo)
        var backCalled = false
        compose.setContent {
            MioTheme {
                RegexDetailScreen(
                    scriptId = "r1",
                    viewModel = vm,
                    onBack = { backCalled = true },
                )
            }
        }
        compose.waitForIdle()

        vm.onFindRegexChange("[unclosed")
        compose.waitForIdle()
        compose.onNodeWithText("保存").performClick()
        compose.waitForIdle()

        assertFalse("非法正则不得自动返回", backCalled)
        assertTrue("非法正则不得调用 upsert", repo.upserts.isEmpty())
        compose.onNodeWithText("放弃").assertIsDisplayed().performClick()
        compose.waitForIdle()
        assertTrue("点击放弃后可安全离开", backCalled)
    }

    @Test
    fun `新建草稿补全合法正则后保存落库并返回`() {
        val repo = FakeRegexRepository()
        val vm = RegexDetailViewModel(repo)
        var backCalled = false
        compose.setContent {
            MioTheme {
                RegexDetailScreen(
                    scriptId = "",
                    groupId = "g1",
                    initialName = "去思维链",
                    viewModel = vm,
                    onBack = { backCalled = true },
                )
            }
        }
        compose.waitForIdle()

        vm.onFindRegexChange("<think>.*?</think>")
        compose.waitForIdle()
        compose.onNodeWithText("保存").performClick()
        compose.waitForIdle()

        assertTrue("合法新建脚本保存后完成返回", backCalled)
        assertEquals("去思维链", repo.upserts.single().name)
        assertEquals("g1", repo.upserts.single().groupId)
        assertEquals("<think>.*?</think>", repo.upserts.single().findRegex)
    }
}
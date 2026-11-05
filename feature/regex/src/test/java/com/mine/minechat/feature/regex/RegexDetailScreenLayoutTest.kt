package com.mine.minechat.feature.regex

import androidx.compose.ui.test.junit4.createComposeRule
import com.mine.minechat.core.designsystem.theme.MineChatTheme
import com.mine.minechat.core.domain.repository.RegexRepository
import com.mine.minechat.core.model.RegexScript
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

// 正则脚本编辑器 Compose 布局冒烟（Robolectric）：只挂载抓约束违反，不点不测外观
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class RegexDetailScreenLayoutTest {

    @get:Rule
    val compose = createComposeRule()

    private class FakeRegexRepository(private val script: RegexScript? = null) : RegexRepository {
        override val globalScripts: Flow<List<RegexScript>> = MutableStateFlow(emptyList())
        override fun observeByOwner(assistantId: String): Flow<List<RegexScript>> = MutableStateFlow(emptyList())
        override fun observeByPreset(presetId: String): Flow<List<RegexScript>> = MutableStateFlow(emptyList())
        override fun observeByGroup(groupId: String): Flow<List<RegexScript>> = MutableStateFlow(emptyList())
        override suspend fun getByPreset(presetId: String): List<RegexScript> = emptyList()
        override suspend fun getById(id: String): RegexScript? = script
        override suspend fun getByIds(ids: List<String>): List<RegexScript> = emptyList()
        override suspend fun getPrivateForAssistant(assistantId: String): List<RegexScript> = emptyList()
        override suspend fun upsert(script: RegexScript) = Unit
        override suspend fun delete(id: String) = Unit
    }

    private fun screen(scriptId: String) {
        compose.setContent {
            MineChatTheme {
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
}
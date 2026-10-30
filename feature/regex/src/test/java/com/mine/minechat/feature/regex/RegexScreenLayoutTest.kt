package com.mine.minechat.feature.regex

import androidx.compose.ui.test.junit4.createComposeRule
import com.mine.minechat.core.designsystem.theme.MineChatTheme
import com.mine.minechat.core.domain.repository.RegexGroupRepository
import com.mine.minechat.core.domain.repository.RegexRepository
import com.mine.minechat.core.model.RegexGroup
import com.mine.minechat.core.model.RegexScript
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * 正则脚本列表页 **Compose 布局冒烟**（Robolectric / JVM）。
 *
 * 只 `setContent` + `waitForIdle`，抓布局期约束违反。**不点、不测外观**。
 *
 * 页面主体 `RegexScreenContent` 是 private，只能经公开的 [RegexScreen] 挂载——
 * 故直接 `new` 一个带空仓库 fake 的 VM 传入（不走 Koin）。
 * 本页 `contentScrollable = false`（内容区自持 LazyColumn），是最容易踩
 * 「双层滚动 / 无界高度」的一类形态，空/有数据两条都挂。
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class RegexScreenLayoutTest {

    @get:Rule
    val compose = createComposeRule()

    private class FakeRegexRepository(scripts: List<RegexScript>) : RegexRepository {
        override val globalScripts: Flow<List<RegexScript>> = MutableStateFlow(scripts)
        override fun observeByOwner(assistantId: String): Flow<List<RegexScript>> = MutableStateFlow(emptyList())
        override fun observeByPreset(presetId: String): Flow<List<RegexScript>> = MutableStateFlow(emptyList())
        override fun observeByGroup(groupId: String): Flow<List<RegexScript>> = MutableStateFlow(emptyList())
        override suspend fun getByPreset(presetId: String): List<RegexScript> = emptyList()
        override suspend fun getById(id: String): RegexScript? = null
        override suspend fun getByIds(ids: List<String>): List<RegexScript> = emptyList()
        override suspend fun getPrivateForAssistant(assistantId: String): List<RegexScript> = emptyList()
        override suspend fun upsert(script: RegexScript) = Unit
        override suspend fun delete(id: String) = Unit
    }

    private class FakeRegexGroupRepository : RegexGroupRepository {
        override val groupsWithCount: Flow<List<RegexGroup>> = MutableStateFlow(emptyList())
        override suspend fun getById(id: String): RegexGroup? = null
        override suspend fun create(name: String): String = "g1"
        override suspend fun rename(id: String, name: String) = Unit
        override suspend fun delete(id: String) = Unit
    }

    private fun screen(scripts: List<RegexScript>, groupId: String? = null) {
        compose.setContent {
            MineChatTheme {
                RegexScreen(
                    groupId = groupId,
                    viewModel = RegexViewModel(FakeRegexRepository(scripts), FakeRegexGroupRepository()),
                    onBack = {},
                    onScriptClick = {},
                )
            }
        }
        compose.waitForIdle()
    }

    /** 空态（全局库无脚本）：`contentScrollable = false` + `EmptyStateHint.fillMaxSize`。 */
    @Test
    fun `正则脚本列表页空态能完成布局`() {
        screen(emptyList())
    }

    /** 有数据：`contentScrollable = false` 下的 `LazyColumn.fillMaxSize`（脚本卡 + 启停开关）。 */
    @Test
    fun `正则脚本列表页有数据能完成布局`() {
        screen(listOf(RegexScript(id = "r1", name = "去思维链", findRegex = "a")))
    }

    /** 组详情入口（`groupId` 非空）：标题走组名分支，空态文案同组/全局档。 */
    @Test
    fun `正则脚本列表页组入口能完成布局`() {
        screen(emptyList(), groupId = "g1")
    }
}
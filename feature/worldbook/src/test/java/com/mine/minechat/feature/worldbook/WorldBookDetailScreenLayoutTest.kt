package com.mine.minechat.feature.worldbook

import androidx.compose.ui.test.junit4.createComposeRule
import com.mine.minechat.core.designsystem.theme.MineChatTheme
import com.mine.minechat.core.domain.repository.WorldBookRepository
import com.mine.minechat.core.model.WorldBook
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * 世界书详情页 **Compose 布局冒烟**（Robolectric / JVM）。
 *
 * 只 `setContent` + `waitForIdle`，抓布局期约束违反。**不点、不测外观**。
 *
 * 页面主体 `WorldBookDetailContent` 是 private，只能经公开的 [WorldBookDetailScreen] 挂载——
 * 故这里直接 `new` 一个带空仓库 fake 的 VM 传进去（不走 Koin）。VM 只是 state 源，
 * 页面签名与真机一致，测量路径不变。
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class WorldBookDetailScreenLayoutTest {

    @get:Rule
    val compose = createComposeRule()

    /** 空仓库：`getById` 恒 null（未加载态）。 */
    private class FakeWorldBookRepository(private val book: WorldBook? = null) : WorldBookRepository {
        override val globalWorldBooks: Flow<List<WorldBook>> = MutableStateFlow(emptyList())
        override suspend fun ensurePrivateBook(assistantId: String): String = error("未使用")
        override suspend fun getById(id: String): WorldBook? = book
        override suspend fun getByIds(ids: List<String>): List<WorldBook> = emptyList()
        override suspend fun getPrivateForAssistant(assistantId: String): List<WorldBook> = emptyList()
        override suspend fun upsert(worldBook: WorldBook) = Unit
        override suspend fun delete(id: String) = Unit
    }

    private fun screen(book: WorldBook?) {
        compose.setContent {
            MineChatTheme {
                WorldBookDetailScreen(
                    bookId = "b1",
                    viewModel = WorldBookDetailViewModel(FakeWorldBookRepository(book)),
                    onBack = {},
                    onEntryClick = { _, _ -> },
                )
            }
        }
        compose.waitForIdle()
    }

    /** 空态（书不存在 / 未加载）：条目列表空 → 走 in-flow 空态提示。 */
    @Test
    fun `世界书详情页空态能完成布局`() {
        screen(null)
    }

    /**
     * 有书但无条目：`SettingsTabsPage` 单页形态 + `WorldBookEntriesTab` 的空条目提示。
     * `weight(1f)` + `LazyColumn.fillMaxSize` 的组合在这里被真实测量一遍。
     */
    @Test
    fun `世界书详情页无条目能完成布局`() {
        screen(WorldBook(id = "b1", name = "主线设定集"))
    }
}
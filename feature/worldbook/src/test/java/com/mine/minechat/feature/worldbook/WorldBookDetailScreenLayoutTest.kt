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

// 世界书详情页 Compose 布局冒烟（Robolectric / JVM）：经公开 Screen 挂载 + 空 fake 仓库 VM，只验证测量。
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class WorldBookDetailScreenLayoutTest {

    @get:Rule
    val compose = createComposeRule()

    // 空仓库：getById 恒 null（未加载态）。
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

    // 空态（书不存在 / 未加载）：条目列表空，走 in-flow 空态提示。
    @Test
    fun `世界书详情页空态能完成布局`() {
        screen(null)
    }

    // 有书但无条目：单页形态 + 空条目提示，weight(1f)+fillMaxSize 组合被真实测量。
    @Test
    fun `世界书详情页无条目能完成布局`() {
        screen(WorldBook(id = "b1", name = "主线设定集"))
    }
}
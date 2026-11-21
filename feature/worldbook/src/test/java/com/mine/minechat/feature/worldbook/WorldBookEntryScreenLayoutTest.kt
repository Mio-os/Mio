package com.mine.minechat.feature.worldbook

import androidx.compose.ui.test.junit4.createComposeRule
import com.mine.minechat.core.designsystem.theme.MineChatTheme
import com.mine.minechat.core.domain.repository.WorldBookRepository
import com.mine.minechat.core.model.WorldBook
import com.mine.minechat.core.model.WorldBookEntry
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

// 世界书条目编辑页 Compose 布局冒烟（Robolectric / JVM）：经公开 Screen 挂载 + 空 fake 仓库 VM，只验证测量。
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class WorldBookEntryScreenLayoutTest {

    @get:Rule
    val compose = createComposeRule()

    private class FakeWorldBookRepository(private val book: WorldBook?) : WorldBookRepository {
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
                WorldBookEntryScreen(
                    bookId = "b1",
                    entryId = "e1",
                    viewModel = WorldBookEntryViewModel(FakeWorldBookRepository(book)),
                    onBack = {},
                )
            }
        }
        compose.waitForIdle()
    }

    // 空仓库（未加载）：三页签骨架 + 内容页签的空表单。
    @Test
    fun `世界书条目页空态能完成布局`() {
        screen(null)
    }

    // 条目存在：loaded=true 的正式表单。
    @Test
    fun `世界书条目页有数据能完成布局`() {
        screen(WorldBook(id = "b1", name = "主线设定集", entries = listOf(WorldBookEntry(entryId = "e1"))))
    }
}
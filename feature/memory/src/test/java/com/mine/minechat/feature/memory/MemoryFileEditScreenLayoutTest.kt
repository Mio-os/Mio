package com.mine.minechat.feature.memory

import androidx.compose.ui.test.junit4.createComposeRule
import com.mine.minechat.core.designsystem.theme.MineChatTheme
import com.mine.minechat.core.domain.repository.MemoryRepository
import com.mine.minechat.core.model.MemoryCategory
import com.mine.minechat.core.model.MemoryConsolidationRun
import com.mine.minechat.core.model.MemoryFile
import com.mine.minechat.core.model.MemoryScope
import com.mine.minechat.core.model.MemoryWriteResult
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * 记忆文件编辑页 **Compose 布局冒烟**（Robolectric / JVM）。
 *
 * 骨架归属：[MemoryFileEditScreen] 里套的是 `SettingsPage`（骨架自滚），正文
 * [MemoryFileEditFields] 是 `private`，故走公开 Screen + 显式传入的 fake 仓库 VM
 * （同 `feature:settings` / `feature:tools` 既有做法）。
 *
 * 只 `setContent` + `waitForIdle`：不点、不测外观——判断的是「这棵树能不能被测量」。
 */
@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class MemoryFileEditScreenLayoutTest {

    @get:Rule
    val compose = createComposeRule()

    /** viewModelScope 落 unconfined：`load()` 同步跑完 ⇒ 首帧就带 fake 数据进组合。 */
    @Before
    fun setUp() = Dispatchers.setMain(UnconfinedTestDispatcher())

    @After
    fun tearDown() = Dispatchers.resetMain()

    /**
     * 只服务本测试的仓库替身：**读得到、写不炸**的最小实现。
     * 页面 mount 时只跑 `getFile` 读路径（冒烟不点保存），其余入口一律 no-op。
     */
    private class LayoutMemoryRepository(private val file: MemoryFile?) : MemoryRepository {
        override fun filesFlow(scope: MemoryScope): Flow<List<MemoryFile>> = flowOf(emptyList())
        override suspend fun getFiles(scope: MemoryScope): List<MemoryFile> = emptyList()
        override suspend fun getFile(
            scope: MemoryScope,
            category: MemoryCategory,
            name: String,
        ): MemoryFile? = file

        override suspend fun writeFile(
            scope: MemoryScope,
            category: MemoryCategory,
            name: String,
            content: String,
            ifVersion: String?,
        ): MemoryWriteResult = MemoryWriteResult.Success(null)

        override suspend fun replaceInFile(
            scope: MemoryScope,
            category: MemoryCategory,
            name: String,
            oldStr: String,
            newStr: String,
            ifVersion: String?,
        ): MemoryWriteResult = MemoryWriteResult.Success(null)

        override suspend fun appendToFile(
            scope: MemoryScope,
            category: MemoryCategory,
            name: String,
            line: String,
            ifVersion: String?,
        ): MemoryWriteResult = MemoryWriteResult.Success(null)

        override suspend fun deleteFile(
            scope: MemoryScope,
            category: MemoryCategory,
            name: String,
            ifVersion: String?,
        ): MemoryWriteResult = MemoryWriteResult.Success(null)

        override suspend fun updateFileFields(
            scope: MemoryScope,
            category: MemoryCategory,
            name: String,
            newName: String,
            description: String,
            aliases: List<String>,
            body: String,
        ): MemoryWriteResult = MemoryWriteResult.Success(file)

        override suspend fun deleteScopeFiles(scope: MemoryScope) = Unit
        override suspend fun setPinned(
            scope: MemoryScope,
            category: MemoryCategory,
            name: String,
            pinned: Boolean,
            sortOrder: Int,
        ) = Unit

        override suspend fun reorderPinned(
            scope: MemoryScope,
            category: MemoryCategory,
            orderedNames: List<String>,
        ) = Unit

        override suspend fun deleteSessionMemory(sessionId: String) = Unit
        override suspend fun deleteGlobalProgressByMessages(messageIds: List<String>) = Unit
        override fun runsFlow(scope: MemoryScope): Flow<List<MemoryConsolidationRun>> = flowOf(emptyList())
        override suspend fun clearRuns(scope: MemoryScope) = Unit
    }

    private fun screen(file: MemoryFile?) {
        val viewModel = MemoryFileEditViewModel(LayoutMemoryRepository(file))
        compose.setContent {
            MineChatTheme {
                MemoryFileEditScreen(
                    name = "个人档案",
                    viewModel = viewModel,
                    onBack = {},
                )
            }
        }
        compose.waitForIdle()
    }

    /** notFound 空态：`getFile` 回 null ⇒ 页内 error 提示行 + 四框全空（约束最容易被忽略的一条）。 */
    @Test
    fun `记忆编辑页空态能完成布局`() {
        screen(null)
    }

    /** 有数据：四字段回填 + 字节数行。 */
    @Test
    fun `记忆编辑页有数据能完成布局`() {
        screen(
            MemoryFile(
                category = MemoryCategory.PROFILE,
                name = "个人档案",
                content = "---\nname: 个人档案\n---\n\n- 不吃香菜",
                updatedAt = 0L,
            ),
        )
    }
}
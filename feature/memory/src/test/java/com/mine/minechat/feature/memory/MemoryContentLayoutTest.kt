package com.mine.minechat.feature.memory

import androidx.compose.ui.test.junit4.createComposeRule
import com.mine.minechat.core.designsystem.theme.MineChatTheme
import com.mine.minechat.core.model.MemoryCategory
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * 记忆页 **Compose 布局冒烟**（Robolectric / JVM）。
 *
 * 只 `setContent` + `waitForIdle`，抓布局期约束违反（双层滚动 / 无限高度测量 /
 * `fillMaxSize` 落在无界容器）。**不点、不测外观** —— 判断的是「这棵树能不能被测量」。
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class MemoryContentLayoutTest {

    @get:Rule
    val compose = createComposeRule()

    private fun content(shown: Map<MemoryCategory, List<com.mine.minechat.core.model.MemoryFile>>) {
        compose.setContent {
            MineChatTheme {
                AssistantMemoryContent(
                    title = "角色记忆",
                    shown = shown,
                    tab = 0,
                    onTabSelect = {},
                    onBack = {},
                    onFileClick = { _, _ -> },
                    onAddFile = {},
                    onOrganize = {},
                    organizeLabel = "沉淀角色记忆",
                    onTogglePin = { _, _ -> },
                    onMove = { _, _ -> },
                    onDragFinished = {},
                )
            }
        }
        compose.waitForIdle()
    }

    /** 空态：两栏都空（`EmptyStateHint` 的 `fillMaxSize` 落在页签内容槽里，同样要有界）。 */
    @Test
    fun `记忆页空态能完成布局`() {
        content(emptyMap())
    }

    /** 有数据：卡片列表（自带滚动）。 */
    @Test
    fun `记忆页有数据能完成布局`() {
        content(
            mapOf(
                MemoryCategory.PROFILE to listOf(
                    com.mine.minechat.core.model.MemoryFile(
                        category = MemoryCategory.PROFILE,
                        name = "memory",
                        content = "内容",
                        updatedAt = 0L,
                    ),
                ),
            ),
        )
    }
}
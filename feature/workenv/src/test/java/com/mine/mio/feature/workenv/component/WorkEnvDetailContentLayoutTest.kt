package com.mine.mio.feature.workenv.component

import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onNodeWithText
import com.mine.mio.core.designsystem.theme.MioTheme
import com.mine.mio.core.model.WorkEnvCapability
import com.mine.mio.core.model.WorkEnvFileEntry
import com.mine.mio.feature.workenv.WorkEnvDetailUiState
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

// 工作环境详情页 Compose 布局冒烟（Robolectric / JVM）：
// 只 setContent + waitForIdle，判断这棵树能不能被测量。
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class WorkEnvDetailContentLayoutTest {

    @get:Rule
    val compose = createComposeRule()

    private fun content(uiState: WorkEnvDetailUiState) {
        compose.setContent {
            MioTheme {
                WorkEnvDetailContent(
                    uiState = uiState,
                    onBack = {},
                    onTabSelect = {},
                    onNameChange = {},
                    onEntryClick = {},
                    onBreadcrumbClick = {},
                    onNavigateUp = {},
                    onCreateEntry = { _, _ -> },
                    onDialogDismiss = {},
                    onDeleteFileRequest = {},
                    onDeleteFileConfirm = {},
                    onImportClick = {},
                    onExportClick = {},
                )
            }
        }
        compose.waitForIdle()
    }

    // 配置页签：名称框 + 未装容器 + 底部详情/导出两动作圆。
    @Test
    fun `工作环境详情配置页能完成布局`() {
        content(WorkEnvDetailUiState())
    }

    // 文件页签空态：默认 workspace 且目录为空 + 返回上一级/新建两动作圆。
    @Test
    fun `工作环境详情文件页空态能完成布局`() {
        content(WorkEnvDetailUiState(tab = 1))
    }

    // 文件页签有数据：目录/文件两种行。
    @Test
    fun `工作环境详情文件页有数据能完成布局`() {
        content(
            WorkEnvDetailUiState(
                tab = 1,
                entries = listOf(
                    WorkEnvFileEntry(name = "设定", relPath = "workspace/设定", isDirectory = true),
                    WorkEnvFileEntry(name = "大纲.md", relPath = "workspace/大纲.md", isDirectory = false),
                ),
            ),
        )
    }

    // 文件页签停容器根：返回上一级圆禁用分支。
    @Test
    fun `工作环境详情文件页容器根能完成布局`() {
        content(WorkEnvDetailUiState(tab = 1, currentPath = ""))
    }

    // 非容器节点（桌面/云端 supportsContainer=false）：隐藏 Android 专属容器安装与路径行。
    @Test
    fun `工作环境详情配置页在非容器节点隐藏容器装卸行`() {
        content(
            WorkEnvDetailUiState(
                name = "桌面工作环境",
                capability = WorkEnvCapability(
                    abi = "x86_64",
                    ripgrep = true,
                    toybox = false,
                    supportsContainer = false,
                ),
            ),
        )
        compose.onNodeWithText("工作环境").assertIsDisplayed()
        compose.onAllNodesWithText("名称").onFirst().assertIsDisplayed()
        compose.onAllNodesWithText("容器状态").assertCountEquals(0)
        compose.onAllNodesWithText("容器路径").assertCountEquals(0)
    }

    // 支持容器的节点（Android JVM / Android Rust）：完整展示容器状态与路径行。
    @Test
    fun `工作环境详情配置页在容器节点展示容器装卸行`() {
        content(
            WorkEnvDetailUiState(
                name = "手机容器",
                capability = WorkEnvCapability(
                    abi = "arm64-v8a",
                    ripgrep = true,
                    toybox = true,
                    proot = true,
                    supportsContainer = true,
                ),
            ),
        )
        compose.onNodeWithText("容器状态").assertIsDisplayed()
        compose.onNodeWithText("容器路径").assertIsDisplayed()
    }
}

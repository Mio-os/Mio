package com.mine.minechat.feature.workenv.component

import androidx.compose.ui.test.junit4.createComposeRule
import com.mine.minechat.core.designsystem.theme.MineChatTheme
import com.mine.minechat.core.model.WorkEnvFileEntry
import com.mine.minechat.feature.workenv.WorkEnvDetailUiState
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
            MineChatTheme {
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
                    onInstallClick = {},
                    onReinstallClick = {},
                    onInstallUrlChange = {},
                    onInstallConfirm = {},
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
}

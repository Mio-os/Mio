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

/**
 * 工作环境详情页 **Compose 布局冒烟**（Robolectric / JVM）。
 *
 * 只 `setContent` + `waitForIdle`：不点、不测外观 —— 判断的是「这棵树能不能被测量」。
 *
 * 页面主体 [WorkEnvDetailContent]：`SettingsTabsPage` 骨架（悬浮药丸 + 内容从药丸下穿过），
 * 三个页签各自收 `weight(1f)` 的有界高度并**各自纵滚**（骨架本身不滚）：
 *  - 配置页签：容器状态 + 绑定信息（空状态 = 未装容器）；
 *  - 文件页签：面包屑 + 条目列表（空目录 = `EmptyStateHint(fillMaxSize)`，高风险空态）；
 *  - 设置页签：名称 / 基本信息 / 能力档案 / 数据区。
 */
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
                    onDialogDismiss = {},
                    onDeleteFileRequest = {},
                    onDeleteFileConfirm = {},
                    onImportClick = {},
                    onExportClick = {},
                    onDeleteEnvRequest = {},
                    onDeleteEnvConfirm = {},
                    onInstallClick = {},
                    onReinstallClick = {},
                    onInstallUrlChange = {},
                    onInstallConfirm = {},
                )
            }
        }
        compose.waitForIdle()
    }

    /** 配置页签：容器未安装 + 空实体名 ⇒ 顶栏回落页面标题，绑定区走全默认分支。 */
    @Test
    fun `工作环境详情配置页能完成布局`() {
        content(WorkEnvDetailUiState())
    }

    /** 文件页签空态：默认落在 `workspace` 且目录为空 ⇒ 面包屑 + `EmptyStateHint(fillMaxSize)`。 */
    @Test
    fun `工作环境详情文件页空态能完成布局`() {
        content(WorkEnvDetailUiState(tab = 1))
    }

    /** 文件页签有数据：面包屑 + 条目卡片列（目录/文件两种行）。 */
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

    /** 设置页签：名称输入框 + 基本信息 + 能力档案 + 数据区（自带纵滚，撞悬浮药丸底部避让）。 */
    @Test
    fun `工作环境详情设置页能完成布局`() {
        content(WorkEnvDetailUiState(tab = 2))
    }
}
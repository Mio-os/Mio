package com.mine.mio.feature.tools

import androidx.compose.ui.test.junit4.createComposeRule
import com.mine.mio.core.designsystem.theme.MioTheme
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

// 本地工具集详情页 Compose 布局冒烟（Robolectric / JVM）：一个工具一张可编辑描述卡。
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class LocalToolsDetailScreenLayoutTest {

    @get:Rule
    val compose = createComposeRule()

    @get:Rule
    val mainDispatcher = MainDispatcherRule()

    private fun screen(groupId: String, toolNames: List<String>) {
        val viewModel = LocalToolsDetailViewModel(
            FakeToolCatalog(toolNames.map { fakeTool(it, groupId) }),
            FakeToolDescriptionRepository(),
        )
        compose.setContent {
            MioTheme {
                LocalToolsDetailScreen(
                    groupId = groupId,
                    viewModel = viewModel,
                    onBack = {},
                    onSettingsClick = {},
                )
            }
        }
        compose.waitForIdle()
    }

    // 空态：该组一个工具都没有 ⇒ 内容列为空，骨架仍须可测量。
    @Test
    fun `本地工具详情页空态能完成布局`() {
        screen(groupId = "web_fetch", toolNames = emptyList())
    }

    // 有数据：无组级配置项的组（网页抓取）⇒ 顶栏不出现设置按钮。
    @Test
    fun `本地工具详情页有数据能完成布局`() {
        screen(groupId = "web_fetch", toolNames = listOf("web_fetch"))
    }

    // device 组：顶栏多一个设置按钮（本机 Android 节点骨架配置不同，单独测一条）。
    @Test
    fun `本地工具详情页有配置项的组能完成布局`() {
        screen(groupId = "device", toolNames = listOf("device_observe", "device_act"))
    }
}
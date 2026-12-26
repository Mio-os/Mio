package com.mine.mio.core.designsystem.component

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.isRoot
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import com.mine.mio.core.designsystem.theme.MioTheme
import com.mine.mio.core.model.ModelInfo
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

// 模型锚定菜单冒烟（Robolectric / JVM）：菜单展开后能完成布局、模型名上屏。
// 钉的回归点：M3 DropdownMenu 的内容挂 Modifier.width(IntrinsicSize.Max)，会向子节点索取固有宽度；
// 菜单里一旦放 LazyColumn（SubcomposeLayout，答不出固有尺寸）就抛 IllegalStateException 当场闪退
// （2026-11-06 真机连续两次崩溃）。故菜单列表必须是「普通 Column + verticalScroll」。
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class ModelSelectMenuLayoutTest {

    @get:Rule
    val compose = createComposeRule()

    @Test
    fun `展开菜单可完成布局且模型名上屏`() {
        compose.setContent {
            MioTheme {
                ModelSelectMenu(
                    models = listOf(
                        ModelInfo(
                            id = "m1",
                            wireId = "deepseek-chat",
                            name = "DeepSeek Chat",
                            providerId = "p1",
                            providerName = "DeepSeek",
                        ),
                        ModelInfo(
                            id = "m2",
                            wireId = "gpt-4o",
                            name = "GPT-4o",
                            providerId = "p2",
                            providerName = "OpenAI",
                        ),
                    ),
                    currentModelId = "m1",
                    onSelect = {},
                    onDismissRequest = {},
                    expanded = true,
                )
            }
        }
        // ① 不抛（固有宽度测量若下探到 SubcomposeLayout，这里就炸）
        compose.waitForIdle()
        // ② 两个模型名都上屏（列表真的量出并渲染了）
        listOf("DeepSeek Chat", "GPT-4o").forEach { name ->
            val nodes = compose.onAllNodesWithText(name, substring = true).fetchSemanticsNodes()
            assertTrue("模型名未上屏：$name", nodes.isNotEmpty())
        }
        // ③ 提供商分区段头也在（模型行缩进在段头之下，归属靠缩进差表达）
        listOf("DeepSeek", "OpenAI").forEach { provider ->
            val nodes = compose.onAllNodesWithText(provider, substring = true).fetchSemanticsNodes()
            assertTrue("提供商段头未上屏：$provider", nodes.isNotEmpty())
        }
        // ③ 菜单窗有真实尺寸（零尺寸 = 布局没完成）。DropdownMenu 是独立子窗 ⇒ 语义树里有两个 root，
        //    只要求其中存在一个有尺寸的（主窗 0×0、菜单窗 320×428）
        val roots = compose.onAllNodes(isRoot()).fetchSemanticsNodes()
        assertTrue(
            "菜单窗未布局出尺寸：${roots.map { it.size }}",
            roots.any { it.size.width > 0 && it.size.height > 0 },
        )
    }

    @Test
    fun `空模型列表展开菜单有尺寸并显示暂无`() {
        compose.setContent {
            MioTheme {
                ModelSelectMenu(
                    models = emptyList(),
                    currentModelId = "",
                    onSelect = {},
                    onDismissRequest = {},
                    expanded = true,
                )
            }
        }
        compose.waitForIdle()
        val emptyNodes = compose.onAllNodesWithText("暂无").fetchSemanticsNodes()
        assertTrue("空态文案未上屏", emptyNodes.isNotEmpty())
        val roots = compose.onAllNodes(isRoot()).fetchSemanticsNodes()
        assertTrue(
            "空态菜单窗未布局出尺寸：${roots.map { it.size }}",
            roots.any { it.size.width > 0 && it.size.height > 0 },
        )
    }

    @Test
    fun `单选弹窗空列表默认显示暂无`() {
        compose.setContent {
            MioTheme {
                SingleOptionPickerDialog(
                    title = "选择预设",
                    options = emptyList(),
                    selectedId = null,
                    onSelect = {},
                    onDismiss = {},
                )
            }
        }
        compose.waitForIdle()
        val emptyNodes = compose.onAllNodesWithText("暂无").fetchSemanticsNodes()
        assertTrue("单选弹窗空态文案未上屏", emptyNodes.isNotEmpty())
    }

    @Test
    fun `通用模型绑定行点击选换且长按整行清除`() {
        var selectedId by mutableStateOf("")
        val events = mutableListOf<String>()
        val models = listOf(
            ModelInfo(
                id = "m1",
                wireId = "bge-reranker",
                name = "BGE Reranker",
                providerId = "p1",
                providerName = "BAAI",
            ),
            ModelInfo(
                id = "m2",
                wireId = "jina-reranker",
                name = "Jina Reranker",
                providerId = "p2",
                providerName = "Jina",
            ),
        )
        compose.setContent {
            MioTheme {
                val row = rememberModelBinding(
                    title = "排序模型",
                    selectedId = selectedId,
                    models = models,
                    onSelect = {
                        events += it
                        selectedId = it
                    },
                    description = "可选，用于重排",
                    noneText = "未选择",
                )
                CardGroup { row() }
            }
        }
        compose.waitForIdle()
        // 点击打开菜单并选中模型
        compose.onNodeWithText("排序模型").performClick()
        compose.waitForIdle()
        compose.onNodeWithText("BGE Reranker").performClick()
        compose.waitForIdle()
        assertEquals("m1", selectedId)

        // 已有模型时再次点击更换
        compose.onNodeWithText("排序模型").performClick()
        compose.waitForIdle()
        compose.onNodeWithText("Jina Reranker").performClick()
        compose.waitForIdle()
        assertEquals("m2", selectedId)

        // 已有模型时长按整行直接清除
        compose.onNodeWithText("排序模型").performTouchInput { longClick() }
        compose.waitForIdle()
        assertEquals("", selectedId)
        assertEquals(listOf("m1", "m2", ""), events)

        // 已清空后再次长按不再触发清除回调
        compose.onNodeWithText("排序模型").performTouchInput { longClick() }
        compose.waitForIdle()
        assertEquals(listOf("m1", "m2", ""), events)
    }

    @Test
    @Config(sdk = [36], qualifiers = "w240dp-h640dp-mdpi")
    fun `超窄分屏窗口下模型菜单宽度收敛在视口安全区内不溢出`() {
        compose.setContent {
            MioTheme {
                ModelSelectMenu(
                    models = listOf(
                        ModelInfo(
                            id = "m1",
                            wireId = "gpt-4o",
                            name = "GPT-4o",
                            providerId = "p1",
                            providerName = "OpenAI",
                        ),
                    ),
                    currentModelId = "m1",
                    onSelect = {},
                    onDismissRequest = {},
                    expanded = true,
                )
            }
        }
        compose.waitForIdle()
        val popupWidths = compose.onAllNodes(isRoot())
            .fetchSemanticsNodes()
            .map { it.size.width }
            .filter { it > 0 }
        assertTrue("未找到已布局的菜单弹窗根节点", popupWidths.isNotEmpty())
        assertTrue(
            "240dp(mdpi) 窗口下菜单宽度不得超出 208px 安全区（实际=$popupWidths）",
            popupWidths.all { it <= 208 },
        )
    }

    @Test
    fun `超过 20 项的大模型列表切入 LazyColumn 仍可正常布局并响应点选`() {
        var selectedId = ""
        val models = (1..60).map { idx ->
            val providerIdx = (idx - 1) / 10 + 1
            ModelInfo(
                id = "m-$idx",
                wireId = if (idx % 2 == 0) "gpt-4o" else "claude-sonnet-4",
                name = "Model #$idx",
                providerId = "p-$providerIdx",
                providerName = "Provider $providerIdx",
            )
        }
        compose.setContent {
            MioTheme {
                ModelSelectMenu(
                    models = models,
                    currentModelId = "m-1",
                    onSelect = { selectedId = it },
                    onDismissRequest = {},
                    expanded = true,
                )
            }
        }
        compose.waitForIdle()
        val roots = compose.onAllNodes(isRoot()).fetchSemanticsNodes()
        assertTrue(
            "大列表菜单窗未布局出尺寸：${roots.map { it.size }}",
            roots.any { it.size.width > 0 && it.size.height > 0 },
        )
        compose.onNodeWithText("Provider 1").assertExists()
        compose.onNodeWithText("Model #2").performClick()
        compose.waitForIdle()
        assertEquals("m-2", selectedId)
    }
}
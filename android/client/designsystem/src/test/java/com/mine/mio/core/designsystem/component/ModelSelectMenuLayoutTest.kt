package com.mine.mio.core.designsystem.component

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isRoot
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performTouchInput
import com.mine.mio.core.designsystem.theme.MioTheme
import com.mine.mio.core.designsystem.theme.style.ColorSpec
import com.mine.mio.core.designsystem.theme.style.CompiledSurfacePack
import com.mine.mio.core.designsystem.theme.style.DesignSystemFakeBootstrapRule
import com.mine.mio.core.designsystem.theme.style.DesignSystemTestFixtures
import com.mine.mio.core.designsystem.theme.style.FillSpec
import com.mine.mio.core.designsystem.theme.style.ShadowLayerSpec
import com.mine.mio.core.designsystem.theme.style.SurfaceSlot
import com.mine.mio.core.designsystem.theme.style.SurfaceSpec
import com.mine.mio.core.model.ModelInfo
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.rules.RuleChain
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

// 模型锚定菜单冒烟（Robolectric / JVM）：菜单展开后能完成布局、模型名上屏，并覆盖阈值切换与大列表滚动/解绑。
// 钉的回归点：M3 DropdownMenuPopup 内层挂 Modifier.width(IntrinsicSize.Max)，会向子节点索取固有尺寸；
// 20 项及以下走「普通 Column + verticalScroll」自适应高度，超过 20 项切入固定 size(menuWidth, ModelMenuMaxHeight)
// 的 LazyColumn，由外层固定尺寸短路固有查询，彻底杜绝 SubcomposeLayout 固有测量闪退并保证 100+ 模型流畅滚动。
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class ModelSelectMenuLayoutTest {

    private val bootstrap = DesignSystemFakeBootstrapRule()
    private val compose = createComposeRule()

    @get:Rule
    val ruleChain: RuleChain = RuleChain.outerRule(bootstrap).around(compose)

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

    @Test
    fun `恰好 20 项紧凑边界与重复空 id 可正常布局、长按解绑并滚到底`() {
        val boundaryModels = (1..19).map { idx ->
            ModelInfo(
                id = if (idx <= 2) "" else "b-$idx",
                wireId = "gpt-4o",
                name = "Compact #$idx",
                providerId = "p-compact",
                providerName = "OpenAI",
            )
        }
        var deselected = 0
        compose.setContent {
            MioTheme {
                ModelSelectMenu(
                    models = boundaryModels,
                    currentModelId = "b-3",
                    onSelect = {},
                    onDismissRequest = {},
                    expanded = true,
                    onDeselect = { deselected++ },
                )
            }
        }
        compose.waitForIdle()
        val verticalScroller = compose.onNode(
            SemanticsMatcher.keyIsDefined(SemanticsProperties.VerticalScrollAxisRange),
        )
        assertTrue(
            "20 项应保持紧凑 Column（无 LazyColumn CollectionInfo）",
            SemanticsProperties.CollectionInfo !in verticalScroller.fetchSemanticsNode().config,
        )
        compose.onNodeWithText("Compact #3").performTouchInput { longClick() }
        compose.waitForIdle()
        assertEquals("长按当前选中模型应触发解绑（20 项紧凑边界）", 1, deselected)
        verticalScroller.performScrollToNode(hasText("Compact #19"))
        compose.onNodeWithText("Compact #19").assertExists()
    }

    @Test
    fun `超过 20 项（21 项边界）切入 LazyColumn 时重复空 id 去重、滚到底与长按解绑均正常`() {
        val boundaryModels = (1..20).map { idx ->
            ModelInfo(
                id = if (idx <= 2) "" else "l-$idx",
                wireId = "gpt-4o",
                name = "Lazy #$idx",
                providerId = "p-lazy",
                providerName = "OpenAI",
            )
        }
        var deselected = 0
        compose.setContent {
            MioTheme {
                ModelSelectMenu(
                    models = boundaryModels,
                    currentModelId = "l-3",
                    onSelect = {},
                    onDismissRequest = {},
                    expanded = true,
                    onDeselect = { deselected++ },
                )
            }
        }
        compose.waitForIdle()
        val verticalScroller = compose.onNode(
            SemanticsMatcher.keyIsDefined(SemanticsProperties.VerticalScrollAxisRange),
        )
        val collectionInfo = verticalScroller.fetchSemanticsNode().config[SemanticsProperties.CollectionInfo]
        assertEquals("21 项必须切入 LazyColumn 并暴露完整 rowCount=21", 21, collectionInfo.rowCount)
        compose.onNodeWithText("Lazy #3").performTouchInput { longClick() }
        compose.waitForIdle()
        assertEquals("长按当前选中模型应触发解绑（21 项 LazyColumn 边界）", 1, deselected)
        verticalScroller.performScrollToNode(hasText("Lazy #20"))
        compose.onNodeWithText("Lazy #20").assertExists()
    }

    @Test
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    @Config(sdk = [36], qualifiers = "w412dp-h800dp-xhdpi")
    fun `外阴影风格下 ModelSelectMenu 自动预留外阴影安全边距不裁切`() {
        val shadowPack = DesignSystemTestFixtures.fakeClassicPack.copy(
            id = "test_model_menu_outer_shadow",
            surfaceCompiler = { _, _, _, _ ->
                val pack = DesignSystemTestFixtures.fakeFlatSurfacePack { slot ->
                    if (slot == SurfaceSlot.Composer) {
                        SurfaceSpec(
                            fill = FillSpec.Solid(ColorSpec.Absolute(0xFFFFFFFF)),
                            outerShadows = listOf(
                                ShadowLayerSpec(
                                    radiusDp = 0f,
                                    offsetXDp = 6f,
                                    offsetYDp = 6f,
                                    spreadDp = 0f,
                                    color = ColorSpec.Absolute(0xFF000000),
                                ),
                            ),
                        )
                    } else {
                        SurfaceSpec(fill = FillSpec.Solid(ColorSpec.Absolute(0xFFFFFFFF)))
                    }
                }
                CompiledSurfacePack(
                    glassAllowedSlots = pack,
                    opaqueFallbackSlots = pack,
                    semantics = DesignSystemTestFixtures.fakeSemantics(supportsGlass = false),
                )
            },
        )

        compose.setContent {
            MioTheme(styleKit = shadowPack) {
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

        val popupNode = compose.onNode(androidx.compose.ui.test.isPopup())
        val popupSize = popupNode.fetchSemanticsNode().size
        val itemRowWidth = compose.onNodeWithText("GPT-4o").fetchSemanticsNode().size.width
        assertTrue(
            "ModelSelectMenu 弹窗根节点宽度(${popupSize.width})须包含 +6dp 外阴影预留并大于内部菜单行宽度($itemRowWidth)",
            popupSize.width >= itemRowWidth + 10,
        )

        val pixels = popupNode.captureToImage().toPixelMap()
        val bottomEdgeShadow = pixels[pixels.width / 2, pixels.height - 2]
        val rightEdgeShadow = pixels[pixels.width - 2, pixels.height / 2]
        assertTrue(
            "ModelSelectMenu 须为 outerShadows 预留 shadowPad，下边缘外阴影像素不可被裁切 (got $bottomEdgeShadow)",
            bottomEdgeShadow.alpha > 0.9f && bottomEdgeShadow.red < 0.1f && bottomEdgeShadow.green < 0.1f && bottomEdgeShadow.blue < 0.1f,
        )
        assertTrue(
            "ModelSelectMenu 须为 outerShadows 预留 shadowPad，右边缘外阴影像素不可被裁切 (got $rightEdgeShadow)",
            rightEdgeShadow.alpha > 0.9f && rightEdgeShadow.red < 0.1f && rightEdgeShadow.green < 0.1f && rightEdgeShadow.blue < 0.1f,
        )
    }
}
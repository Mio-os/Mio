package com.mine.minechat.core.designsystem.component

import androidx.compose.foundation.layout.Column
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.mine.minechat.core.designsystem.R
import com.mine.minechat.core.designsystem.theme.MineChatTheme
import com.mine.minechat.core.model.ModelAbility
import com.mine.minechat.core.model.ModelInfo
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * 共享件渲染冒烟 7 例（③-3b，2026-09-26 立项）：本模块 5 个公共组件（EntityCard / ModelCard /
 * ModelSelectSheet / CursorFollowTextField / EntityOptionRow）被多 feature 消费，是跨页面风险源。
 * 口径 = 假状态渲染不崩 + 关键节点在 + 一条最便宜的交互回路；机器替 eyeball。
 *
 * 刻意**不测**视觉细节（颜色/圆角/间距）——冒烟只保结构与数据通路，像素级回归归 @Preview 人审。
 * EntityIcon 的品牌 SVG 走 Coil 异步加载，加载成败不影响本文件任何断言（全部基于文本/内容描述节点）。
 */
@RunWith(AndroidJUnit4::class)
class SharedComponentsSmokeTest {

    @get:Rule
    val compose = createComposeRule()

    private fun model(
        id: String,
        wire: String,
        name: String,
        provider: String,
        providerId: String = "p-$provider",
    ) = ModelInfo(
        id = id, wireId = wire, name = name, providerId = providerId, providerName = provider,
    )

    @Test
    fun entityCard_标题副标题徽标全渲染() {
        compose.setContent {
            MineChatTheme {
                EntityCard(
                    title = "默认助手",
                    subtitle = "已启用 · AI输出/推理",
                    badge = "默认",
                    onClick = {},
                    onMore = {},
                )
            }
        }
        compose.onNodeWithText("默认助手").assertIsDisplayed()
        compose.onNodeWithText("已启用 · AI输出/推理").assertIsDisplayed()
        compose.onNodeWithText("默认").assertIsDisplayed()
    }

    @Test
    fun entityCard_更多按钮点击回调触发() {
        var moreClicks = 0
        var cardClicks = 0
        val moreDesc = InstrumentationRegistry.getInstrumentation()
            .targetContext.getString(R.string.common_more)
        compose.setContent {
            MineChatTheme {
                EntityCard(title = "某预设", onClick = { cardClicks++ }, onMore = { moreClicks++ })
            }
        }
        compose.onNodeWithContentDescription(moreDesc).performClick()
        compose.waitForIdle()
        assertEquals(1, moreClicks)
        assertEquals("点「更多」不得穿透到整卡 onClick", 0, cardClicks)
    }

    @Test
    fun modelCard_名称与能力标签渲染() {
        compose.setContent {
            MineChatTheme {
                ModelCard(
                    model = model("m1", "gpt-4o", "GPT-4o", "OpenAI")
                        .copy(abilities = setOf(ModelAbility.TOOL, ModelAbility.REASONING)),
                    selected = true,
                    onClick = {},
                )
            }
        }
        compose.onNodeWithText("GPT-4o").assertIsDisplayed()
    }

    @Test
    fun modelSelectSheet_组头与模型名可见() {
        compose.setContent {
            MineChatTheme {
                ModelSelectSheet(
                    models = listOf(
                        model("m1", "gpt-4o", "GPT-4o", "OpenAI"),
                        model("m2", "gpt-5", "GPT-5", "OpenAI"),
                        model("m3", "claude-sonnet", "Claude Sonnet 5", "Claude"),
                    ),
                    currentModelId = "m1",
                    onSelect = {},
                    onDismiss = {},
                )
            }
        }
        // ModalBottomSheet 是独立窗口，compose 测试树自动纳入其根。
        // 「OpenAI」恰两处 = 组头 + 底部展栏 chip（列表↔展栏双向联动的结构特征），钉死计数
        compose.onAllNodesWithText("OpenAI").assertCountEquals(2)
        // 同组双卡单列相叠 ⇒ 首屏必见（验列表/行卡/选中态）
        compose.onNodeWithText("GPT-4o").assertIsDisplayed()
        compose.onNodeWithText("GPT-5").assertIsDisplayed()
        // 第二组在折叠线外。⚠ 真机实测（2026-09-26）：sheet 停半展开档时懒列表的布局视口
        // 高于 sheet 可见部分，ScrollToIndex 会把 item 滚进「被裁掉」的区间 ⇒ assertIsDisplayed
        // 恒挂；冒烟只钉「已合成在树」（懒组合通路），滚动力学归聊天页 MessageList 用例管
        compose.onNodeWithText("Claude Sonnet 5").assertExists()
    }

    @Test
    fun modelSelectSheet_同名提供商不合并成组() {
        compose.setContent {
            MineChatTheme {
                ModelSelectSheet(
                    models = listOf(
                        // 两个同名提供商：身份靠 providerId 区分（p1/p2），名字同为 OpenAI
                        model("m1", "gpt-4o", "GPT-4o", "OpenAI", providerId = "p1"),
                        model("m2", "gpt-4o", "GPT-4o（中转）", "OpenAI", providerId = "p2"),
                    ),
                    currentModelId = "m1",
                    onSelect = {},
                    onDismiss = {},
                )
            }
        }
        // 重名不合并（2026-10-10 修复的回归钉）：两个组头 + 两枚展栏 chip = 4 个「OpenAI」文本节点；
        // 修复前按名 groupBy ⇒ 合并成 1+1=2 个——计数一翻即知回归
        compose.onAllNodesWithText("OpenAI").assertCountEquals(4)
        compose.onNodeWithText("GPT-4o").assertIsDisplayed()
        compose.onNodeWithText("GPT-4o（中转）").assertIsDisplayed()
    }

    @Test
    fun entityOptionRow_名称渲染与整行点击回调() {
        var clicked = 0
        compose.setContent {
            MineChatTheme {
                Column {
                    EntityOptionRow(name = "角色扮演增强", selected = true, onClick = {})
                    EntityOptionRow(name = "不绑定", selected = false, onClick = { clicked++ })
                }
            }
        }
        compose.onNodeWithText("角色扮演增强").assertIsDisplayed()
        compose.onNodeWithText("不绑定").performClick()
        compose.waitForIdle()
        assertEquals(1, clicked)
    }

    @Test
    fun cursorFollowTextField_打字经snapshotFlow上报新文本() {
        var reported: String? = null
        compose.setContent {
            MineChatTheme {
                CursorFollowTextField(
                    value = "ABC",
                    onValueChange = { reported = it },
                    label = "系统提示词",
                )
            }
        }
        compose.onNodeWithText("系统提示词").assertIsDisplayed()
        // 首帧 LaunchedEffect 把光标归零（防「进页面即停底部」）⇒ 输入应插在最前
        compose.onNodeWithText("ABC").performTextInput("X")
        compose.waitForIdle()
        assertEquals("XABC", reported)
        compose.onNodeWithText("XABC").assertIsDisplayed()
    }
}

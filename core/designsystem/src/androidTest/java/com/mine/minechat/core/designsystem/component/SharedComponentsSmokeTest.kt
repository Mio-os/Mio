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

// 共享件渲染冒烟 6 例：公共组件被多 feature 消费是跨页面风险源；
// 口径 = 假状态渲染不崩 + 关键节点在 + 一条最便宜的交互回路；不测视觉细节（归 @Preview 人审）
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
    fun modelSelectMenu_同名提供商不合并成组() {
        compose.setContent {
            MineChatTheme {
                ModelSelectMenu(
                    models = listOf(
                        // 两个同名提供商：身份靠 providerId 区分（p1/p2），名字同为 OpenAI
                        model("m1", "gpt-4o", "GPT-4o", "OpenAI", providerId = "p1"),
                        model("m2", "gpt-4o", "GPT-4o（中转）", "OpenAI", providerId = "p2"),
                    ),
                    currentModelId = "m1",
                    onSelect = {},
                    onDismissRequest = {},
                    expanded = true,
                )
            }
        }
        // 重名不合并：两个「OpenAI」分区段头（原 ModelSelectSheet 弹层版同款回归钉，随组件统一平移）；
        // 修复前按名 groupBy ⇒ 合并成 1 个段头——计数一翻即知回归
        compose.onAllNodesWithText("OpenAI").assertCountEquals(2)
        compose.onNodeWithText("GPT-4o").assertExists()
        compose.onNodeWithText("GPT-4o（中转）").assertExists()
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

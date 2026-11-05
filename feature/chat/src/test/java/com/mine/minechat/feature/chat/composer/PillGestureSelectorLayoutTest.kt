package com.mine.minechat.feature.chat.composer

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import com.mine.minechat.core.designsystem.theme.MineChatTheme
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

// 手势选择器浮层渲染冒烟（Robolectric / JVM）：展开态三枚悬浮圆全部上屏、不抛异常。
// 钉的回归点：① 浮层是页内图层（早期版本误用独立窗 ⇒ 整页触摸被吞）；② 三圆几何与绘制同源。
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class PillGestureSelectorLayoutTest {

    @get:Rule
    val compose = createComposeRule()

    @Test
    fun `展开时三枚悬浮圆全部上屏`() {
        val state = PillGestureOverlayState().apply {
            // 胶囊位于屏幕中下部（root 坐标）；浮层按此矩形定位三圆
            pillRect = Rect(400f, 1200f, 656f, 1264f)
            shown = true
            hoveredZone = ZoneVoice
        }
        compose.setContent {
            MineChatTheme {
                Box(Modifier.fillMaxSize()) {
                    PillGestureSelector(state)
                }
            }
        }
        compose.waitForIdle()
        compose.onNodeWithContentDescription("会话配置").assertExists()
        compose.onNodeWithContentDescription("语音输入").assertExists()
        // ＋ 占位圆沿用「新建会话」文案作为无障碍描述（chat_new_chat）
        compose.onNodeWithContentDescription("新建会话").assertExists()
    }
}
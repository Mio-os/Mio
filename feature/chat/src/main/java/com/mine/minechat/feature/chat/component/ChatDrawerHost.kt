package com.mine.minechat.feature.chat.component

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.DrawerState
import androidx.compose.material3.DrawerValue
import androidx.compose.material3.ModalNavigationDrawer
import androidx.compose.material3.rememberDrawerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.tooling.preview.Preview
import com.mine.minechat.core.designsystem.theme.MineChatTheme
import com.mine.minechat.feature.chat.ChatDrawer

// 挤压模式：抽屉全开（进度 1）时内容层的缩小量（scale 1 → 0.92）；
// 右移量不加系数 = 抽屉宽度 × 进度（1:1 被推着走），壁纸层在内容层内一并变换，原生 scrim 负责压暗
private const val pushContentScaleDrop = 0.08f

/**
 * 聊天页抽屉宿主：ModalNavigationDrawer + [ChatDrawer] 面板 + 挤压模式内容层变换。
 * [drawerState] 由页面持有（BackHandler 关抽屉 / 顶栏开抽屉都要跨层用它）；
 * 面板实测像素宽在内部经 onSizeChanged 收口，不外泄。
 *
 * 挤压模式（[pushSidebar]）：内容层随抽屉手势进度（currentOffset → 0..1）缩小 + 1:1 右移——
 * 进度驱动而非时间动画，拖动跟手、松手随原生 settle 归位；壁纸层（AssistantBackground）由调用方
 * 放进 content 内一并参与变换（2026-09-19 用户明令：背景随页面整体挤压平移+缩放）。
 * 覆盖模式不进分支 → graphicsLayer 恒等变换，等同裸 ModalNavigationDrawer 行为
 * （M3 原生：抽屉 1:1 跟手滑入 + scrim 随 offset 渐显，无 targetValue 键控的淡入淡出）。
 */
@Composable
internal fun ChatDrawerHost(
    drawerState: DrawerState,
    pushSidebar: Boolean,
    onSessionClick: (String) -> Unit,
    content: @Composable () -> Unit,
) {
    // 抽屉面板实测像素宽：ChatDrawer 根 Surface 测量时经 onSizeChanged 上报（= anchoredDraggable
    // 的锚点区间长度），供挤压模式把 currentOffset 换算成 0(关)..1(全开) 进度
    var drawerWidthPx by remember { mutableFloatStateOf(0f) }

    ModalNavigationDrawer(
        drawerState = drawerState,
        drawerContent = {
            ChatDrawer(
                // isOpen = 抽屉开启（含手势过半）：门控底部昼夜时钟卡的 tick 与呼吸动画，关闭即冻结
                active = drawerState.isOpen,
                onSessionClick = onSessionClick,
                modifier = Modifier.onSizeChanged { drawerWidthPx = it.width.toFloat() },
            )
        },
    ) {
        Box(
            Modifier.graphicsLayer {
                if (pushSidebar) {
                    val offset = drawerState.currentOffset
                    // 锚点未就绪时 offset 为 NaN；宽度未测得前也不变换（首帧即恢复）
                    if (!offset.isNaN() && drawerWidthPx > 0f) {
                        // 关闭 → -drawerWidthPx，全开 → 0：归一为 0..1 进度
                        val progress = (1f + offset / drawerWidthPx).coerceIn(0f, 1f)
                        scaleX = 1f - pushContentScaleDrop * progress
                        scaleY = 1f - pushContentScaleDrop * progress
                        translationX = drawerWidthPx * progress
                    }
                }
            },
        ) {
            content()
        }
    }
}

@Preview(showBackground = true)
@Composable
private fun ChatDrawerHostPreview() {
    MineChatTheme {
        ChatDrawerHost(
            drawerState = rememberDrawerState(DrawerValue.Closed),
            pushSidebar = false,
            onSessionClick = {},
        ) {
            Box(Modifier.fillMaxSize())
        }
    }
}

package com.mine.mio.feature.chat.component

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.DrawerState
import androidx.compose.material3.DrawerValue
import androidx.compose.material3.ModalNavigationDrawer
import androidx.compose.material3.rememberDrawerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.tooling.preview.Preview
import com.mine.mio.core.designsystem.theme.MioTheme
import com.mine.mio.feature.chat.ChatDrawer

// 挤压模式：抽屉全开（进度 1）时内容层的缩小量（scale 1 → 0.92）；
// 右移量不加系数 = 抽屉宽度 × 进度（1:1 被推着走），壁纸层在内容层内一并变换，原生 scrim 负责压暗
private const val pushContentScaleDrop = 0.08f

// 聊天页抽屉宿主：ModalNavigationDrawer + ChatDrawer 面板 + 挤压模式内容层变换；drawerState 由页面持有，面板像素宽在内部收口
// 挤压模式：内容层随抽屉手势进度缩小 + 1:1 右移（进度驱动跟手，松手随原生 settle 归位）；覆盖模式 graphicsLayer 恒等，等同裸 ModalNavigationDrawer
@Composable
internal fun ChatDrawerHost(
    drawerState: DrawerState,
    pushSidebar: Boolean,
    browserActive: State<Boolean>,
    onSessionClick: (String) -> Unit,
    onNewChatInWorkspace: (String) -> Unit = {},
    onOpenWorkspaceMemory: (String) -> Unit = {},
    content: @Composable () -> Unit,
) {
    // 抽屉面板实测像素宽：供挤压模式把 currentOffset 换算成 0(关)..1(全开) 进度
    var drawerWidthPx by remember { mutableFloatStateOf(0f) }

    ModalNavigationDrawer(
        drawerState = drawerState,
        // 浏览器全屏/浮窗在场时关闭边缘手势：横向拖拽（含网页滑块验证）必须交给 WebView，
        // 不允许被抽屉手势拦截；最小化（胶囊）态浏览器回调 false，抽屉手势照常可用。
        gesturesEnabled = !browserActive.value,
        drawerContent = {
            ChatDrawer(
                // isOpen = 抽屉开启（含手势过半）：门控底部昼夜时钟卡的 tick 与呼吸动画
                active = drawerState.isOpen,
                onSessionClick = onSessionClick,
                onNewChatInWorkspace = onNewChatInWorkspace,
                onOpenWorkspaceMemory = onOpenWorkspaceMemory,
                modifier = Modifier.onSizeChanged { drawerWidthPx = it.width.toFloat() },
            )
        },
    ) {
        // 关闭挤压模式时不挂载 graphicsLayer，避免整屏内容常驻额外合成层。
        val contentModifier = if (pushSidebar) {
            Modifier.graphicsLayer {
                val offset = drawerState.currentOffset
                // 锚点未就绪时 offset 为 NaN；宽度未测得前也不变换
                if (!offset.isNaN() && drawerWidthPx > 0f) {
                    // 归一为 0..1 进度
                    val progress = (1f + offset / drawerWidthPx).coerceIn(0f, 1f)
                    scaleX = 1f - pushContentScaleDrop * progress
                    scaleY = 1f - pushContentScaleDrop * progress
                    translationX = drawerWidthPx * progress
                }
            }
        } else {
            Modifier
        }
        Box(contentModifier) {
            content()
        }
    }
}

@Preview(showBackground = true)
@Composable
private fun ChatDrawerHostPreview() {
    MioTheme {
        ChatDrawerHost(
            drawerState = rememberDrawerState(DrawerValue.Closed),
            pushSidebar = false,
            browserActive = remember { mutableStateOf(false) },
            onSessionClick = {},
        ) {
            Box(Modifier.fillMaxSize())
        }
    }
}

package com.mine.minechat.feature.chat

import androidx.compose.ui.unit.dp

// 侧边栏抽屉（ChatDrawer）共享尺寸：跨 ChatDrawer.kt 与 component/（SessionDrawerList / AssistantSwitcher）使用。
internal object ChatDimens {
    val drawerElevation = 8.dp
    val drawerItemPadding = 16.dp
    val drawerAssistantAvatarSize = 40.dp
    // 当前会话高亮圆角（50dp = 行高 ~36dp 下的完整胶囊形）
    val drawerSessionHighlightCorner = 50.dp
    // 长按菜单宽：列表测宽与行渲染跨两文件共用 ⇒ 落 feature 级
    val drawerMenuWidth = 144.dp
}
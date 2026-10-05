package com.mine.minechat.feature.chat

import androidx.compose.ui.unit.dp

/** 侧边栏抽屉（ChatDrawer）共享尺寸：跨 ChatDrawer.kt 与 component/（SessionDrawerList / AssistantSwitcher）使用。 */
internal object ChatDimens {
    val drawerElevation = 8.dp
    val drawerItemPadding = 16.dp
    val drawerAssistantAvatarSize = 40.dp
    // 当前会话高亮圆角（50dp = 行高 ~36dp 下的完整胶囊形）
    val drawerSessionHighlightCorner = 50.dp
    // 长按菜单宽（2026-09-25 由 SessionDrawerList 私有常量上提）：列表级测宽算菜单水平偏移要用它，
    // 行渲染也要用它，跨两个文件 ⇒ 落到 feature 级（照 CLAUDE.md「尺寸不内联」的分档）
    val drawerMenuWidth = 144.dp
}
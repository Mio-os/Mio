package com.mine.mio.core.designsystem.component

import androidx.compose.runtime.compositionLocalOf
import androidx.compose.ui.unit.dp

// 悬浮透明顶栏当前让位高（状态栏 + 悬浮顶栏 + 未收起的大标题余高）；
// 随折叠进度从「顶栏 + 大标题」平滑收缩至「顶栏」，由页签页及自持列表消费为顶部内衬。
val LocalSettingsTabsTopInset = compositionLocalOf { 0.dp }

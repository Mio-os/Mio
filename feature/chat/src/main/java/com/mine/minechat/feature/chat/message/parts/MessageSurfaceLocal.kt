package com.mine.minechat.feature.chat.message.parts

import androidx.compose.runtime.Composable
import androidx.compose.runtime.compositionLocalOf
import com.mine.minechat.core.designsystem.theme.style.SurfaceStyle
import com.mine.minechat.core.designsystem.theme.style.untinted

// 消息内容表面的显隐门：「显示消息气泡」开关在消息内部全部表面上的统一作用点，由 MessageBubble 就地提供；
// 关 = 不开玻璃完全隐身、开玻璃无色玻璃；独立窗口（盒子弹窗/图片预览/工具面板）必须重设为 true
internal val LocalMessageSurfaceVisible = compositionLocalOf { true }

// 表面风格过本门：门开 = 原样；门关 = untinted（玻璃转无色玻璃、颗粒/平涂转完全隐身）
@Composable
internal fun SurfaceStyle.respectMessageSurface(): SurfaceStyle =
    if (LocalMessageSurfaceVisible.current) this else untinted()

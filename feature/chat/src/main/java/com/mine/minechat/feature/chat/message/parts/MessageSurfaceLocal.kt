package com.mine.minechat.feature.chat.message.parts

import androidx.compose.runtime.Composable
import androidx.compose.runtime.compositionLocalOf
import com.mine.minechat.core.designsystem.theme.style.SurfaceStyle
import com.mine.minechat.core.designsystem.theme.style.untinted

/**
 * 消息内容表面的显隐门（「显示消息气泡」开关在**消息内部全部表面**上的统一作用点）。
 *
 * 由 `MessageBubble` 就地提供（= `config.messageBubble`），供正文深层与并列容器共读——
 * 代码块 / details / 图片框 / 思考卡 / 摘要卡在 richtext 深几层，逐层加参会改十几个签名；
 * 局部传值零签名改动（同 [LocalBodyStreaming]、`LocalListAnchor` 先例）。
 *
 * 语义 = 既有 `untinted()` 契约的铺开：**关 = 不开玻璃时完全隐身（无填充/无描边/无投影）、
 * 开玻璃时无色玻璃（仍糊 + 发丝边，复杂背景下文字可读）**。此前只有助手/用户气泡吃这条，
 * 其余槽各自恒实心 ⇒ 「气泡关 + 玻璃关 + 图片背景」下正文裸浮、代码块与盒头卡却是实心磨砂板。
 *
 * ⚠ **独立窗口（盒子弹窗 / 图片预览 / 工具面板）必须把本门重设为 `true`**：那些表面要抬出
 * 聊天流读，跟着隐形会变成「一堆字浮在照片上 + 点按区还在」，纯不可读。
 */
internal val LocalMessageSurfaceVisible = compositionLocalOf { true }

/**
 * 表面风格过本门：门开 = 原样；门关 = [untinted]（玻璃转无色玻璃、颗粒/平涂转完全隐身）。
 * 各表面组件解析完槽位后挂一手即可，不改变任何组件签名。
 */
@Composable
internal fun SurfaceStyle.respectMessageSurface(): SurfaceStyle =
    if (LocalMessageSurfaceVisible.current) this else untinted()

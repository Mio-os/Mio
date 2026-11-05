package com.mine.minechat.feature.chat.message

import androidx.compose.runtime.staticCompositionLocalOf

/**
 * 「异步高度已真正落地」的一次性信号（二十一拍·批 3a）。
 *
 * 病根：图片占位 160dp → 真图按比例长高、富内容比值动画收敛、显示换肤异步回灌——这三类高度变化
 * 都不在 Pin 的点火源（parts / 渲染提交 / 可见项）里。生成期还能靠下一个 chunk 顺手抹平；
 * **生成结束后落地 = 底边永久低一截/被输入栏盖住，且不自愈**。
 *
 * 语义是「一次」不是「逐帧反馈环」：消费方只在一个确定时刻调一次（Coil onSuccess / 比值动画
 * finishedListener / 非流式 renderParts 变化），执行侧仍过 [ScrollDirector] 的 blocked 闸。
 * 仅末条气泡 provide（历史消息落地不该把视口拽到底）。
 */
internal val LocalAsyncHeightLanded = staticCompositionLocalOf<() -> Unit> { {} }

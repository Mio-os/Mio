package com.mine.minechat.core.designsystem.component

import androidx.compose.runtime.ProvidableCompositionLocal
import androidx.compose.runtime.compositionLocalOf

/**
 * 「本 Nav 页是否为回退栈顶」信号（app 壳 → feature 页面的下发层）。
 *
 * 由 app 壳导航装配的 entry decorator 逐页提供：本页在回退栈顶（用户当前正在看的页面）为
 * true；转场进行中（本页正在离场被覆盖 / push 了新页 / 已被 pop 出栈但退出动画未完）读值
 * 立即变 false —— 读点在组合内，栈一变就重组，零延迟窗口。
 *
 * **存在理由（2026-10-16 手势被吞事故）**：activity 1.13 起 androidx 的 BackHandler 与
 * nav3 的返回手势 handler 汇入同一 NavigationEventDispatcher，同优先级**后注册者在队头**
 * ——页面内 enabled 的 BackHandler 会在 push 转场期间（旧页仍在组合中、handler 未注销）
 * 抢走返回手势，执行一个在正被覆盖页面上不可见的操作（用户感知：手势被吞、后续返回
 * 跳层）。页面凡以 BackHandler 接管系统返回，enabled 必须以本值为门：非栈顶 = 禁用，
 * 手势才能落回 nav3 的 onBack 正常 pop。
 *
 * 未提供时默认 true：@Preview / 单测 / 无壳环境视为前台，零接入成本。
 */
val LocalNavForeground: ProvidableCompositionLocal<Boolean> = compositionLocalOf { true }

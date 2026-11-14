package com.mine.minechat.core.editor.source

import androidx.compose.runtime.Composable
import androidx.compose.runtime.staticCompositionLocalOf

// 编辑会话注册表的 CompositionLocal（NavHost 装配处 provide，各页面 consume）。
//
// 用 staticCompositionLocalOf：这个值在 NavHost 生命周期内恒定，不会变化；
// static 版本免去每次组合的订阅开销。
//
// 默认 = null 而非 error：这是**可选能力**——feature 页面要能脱离 NavHost 单独预览/测试，
// 且「本宿主不提供全屏编辑」是合法状态。真正必须装配的是导航侧的压栈回调，
// 那一侧缺失时页面自然退回内置小弹窗（见 ChatScreen）。

val LocalEditorSessions = staticCompositionLocalOf<EditorSessionRegistry?> { null }

@Composable
fun rememberEditorSessions(): EditorSessionRegistry? = LocalEditorSessions.current

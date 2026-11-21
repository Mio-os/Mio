package com.mine.minechat.navigation

import androidx.navigation3.runtime.NavKey
import kotlinx.serialization.Serializable

// 通用文本编辑路由（输入框放大 → 全屏编辑器）。
//
// 只带 sessionId（可序列化）：真实 EditorSource 住在 EditorSessionRegistry 里。
// 为什么不把文本或对象塞进路由：文本可能很大、对象不可序列化；且路由要进返回栈
// 并跨进程恢复，塞内存引用等于把非持久化对象当持久化用。
//
// 不变量：push 前调用方必须已 register(sessionId, source)；
// Pop 时由 EditorSessionNavDecorator 清理，编辑器自身不做回写。
@Serializable
data class TextEditorRoute(val sessionId: String) : NavKey

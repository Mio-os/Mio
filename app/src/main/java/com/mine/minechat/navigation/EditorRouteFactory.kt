package com.mine.minechat.navigation

import androidx.navigation3.runtime.NavKey
import com.mine.minechat.core.editor.source.EditorSessionRegistry
import com.mine.minechat.core.editor.source.EditorSource

// 跳转全屏编辑器的统一入口：注册源 + 返回该 push 的路由 key。
//
// 宿主只需：backStack.add(editorRouteFor(sessionId, source, hostKey))
// 把「生成 sessionId→register」这两步收在一个函数里，避免每处重复写、漏一步就是
// 运行时取不到源（编辑器静默退回）。
//
// sessionId 由调用方给稳定值（如 "worldbook:<book>:<entry>:content"）：
// 同一字段重复放大复用同一 id，旧会话被新源覆盖，不会无限累积。
fun EditorSessionRegistry.editorRouteFor(
    sessionId: String,
    source: EditorSource,
    hostKey: NavKey?,
): NavKey {
    register(sessionId, source, hostKey)
    return TextEditorRoute(sessionId)
}

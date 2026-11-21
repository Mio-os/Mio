package com.mine.minechat.navigation

import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.navigation3.runtime.NavEntryDecorator
import androidx.navigation3.runtime.NavKey
import com.mine.minechat.core.editor.source.EditorSessionRegistry

// 编辑会话清理装饰器：在 NavEntry **真正 Pop** 时回收对应会话。
//
// 为什么必须是 NavEntryDecorator 而不是页面里的 DisposableEffect：
//   Nav3 在宿主被编辑器遮挡时会把它移出 Composition —— 此时 DisposableEffect
//   会触发清理，编辑器刚打开就取不到 Source（功能直接不可用）。
//   Nav3 的 onPop 只在「离开 Composition **且** 已不在 backStack」两个条件同时
//   成立时调用（DecoratedNavEntriesKt 的 dispose 实现已验证），被遮挡不触发。
//
// 清理规则：
//   · 编辑器 Entry 被 Pop → 删掉该 sessionId（编辑结束）
//   · 宿主 Entry 被 Pop   → 删掉它名下所有会话（防止编辑器拿着已销毁的宿主 VM）
@Composable
fun rememberEditorSessionCleanupDecorator(
    registry: EditorSessionRegistry,
): NavEntryDecorator<NavKey> = remember(registry) {
    NavEntryDecorator<NavKey>(
        onPop = { contentKey ->
            when (contentKey) {
                is TextEditorRoute -> registry.remove(contentKey.sessionId)
                else -> registry.removeByHost(contentKey)
            }
        },
    ) { entry -> entry.Content() }
}

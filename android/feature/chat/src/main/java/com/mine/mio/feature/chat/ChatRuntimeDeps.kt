package com.mine.mio.feature.chat

import androidx.compose.runtime.Immutable
import androidx.compose.runtime.staticCompositionLocalOf
import com.mine.mio.core.domain.repository.MediaRepository
import com.mine.mio.core.domain.repository.NodeFileRepository
import com.mine.mio.feature.chat.message.parts.A2uiCardHost

/**
 * 聊天树公共运行期依赖句柄（由 [ChatScreenMounts] 在根层一次性下发，彻底消除气泡与附件叶子组件内的
 * `GlobalContext` 偷查与重复 `koinInject`）。
 */
@Immutable
internal data class ChatRuntimeDeps(
    val media: MediaRepository? = null,
    val nodeFiles: NodeFileRepository? = null,
    val a2uiHostOf: ((String) -> A2uiCardHost)? = null,
)

internal val LocalChatRuntimeDeps = staticCompositionLocalOf { ChatRuntimeDeps() }

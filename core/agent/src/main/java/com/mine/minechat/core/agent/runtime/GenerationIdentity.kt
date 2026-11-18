package com.mine.minechat.core.agent.runtime

import com.mine.minechat.core.domain.tool.TurnIdentity

// 一次生成内的当前段身份。仅由安全步边界更新，声明、派发与落库共用它。
class GenerationIdentity(initial: TurnIdentity) {
    var current: TurnIdentity = initial
        private set

    fun move(next: TurnIdentity) {
        current = next.copy(workspace = current.workspace, workspaceConfig = current.workspaceConfig)
    }
}

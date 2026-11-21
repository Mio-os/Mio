package com.mine.minechat.core.workenv.tool

import com.mine.minechat.core.domain.tool.ToolCallContext
import com.mine.minechat.core.domain.workspace.ChangeAnchor
import com.mine.minechat.core.model.ToolResultContent
import com.mine.minechat.core.workenv.filecore.PathGuard
import com.mine.minechat.core.workenv.filecore.RootResolver

internal fun WorkEnvToolContext.modify(
    call: ToolCallContext, root: WorkEnvToolContext.Root.Ok, paths: List<RootResolver.Resolved>,
    content: String? = null, action: () -> ToolResultContent,
): ToolResultContent {
    val reply = call.replyId
    if (call.sessionId.isBlank() || reply.isNullOrBlank()) return action()
    fun untracked(path: String, reason: String) = action().let { it.copy(text = it.text + "（不支持撤回：$path，$reason）") }
    paths.firstOrNull { !it.inWorkspace }?.let {
        return untracked(it.prefix + it.rel, "位于私有工作区之外")
    }
    val workspace = root.dir.canonicalFile
    val relative = paths.map { target ->
        val canonical = PathGuard.resolve(workspace, target.rel) ?: return action()
        if (canonical == workspace) return action()
        PathGuard.firstLink(workspace, target.rel)?.let { return untracked("/workspace/$it", "符号链接") }
        PathGuard.relativeTo(workspace, canonical)
    }
    return engine.changes.record(ChangeAnchor(call.sessionId, reply), root.envId, root.envName, relative,
        content, call.replyParentId ?: call.userMessageId, call.regenerateId,
        { entry -> untracked("/workspace/${entry.rel}", entry.reason) }, action)
}

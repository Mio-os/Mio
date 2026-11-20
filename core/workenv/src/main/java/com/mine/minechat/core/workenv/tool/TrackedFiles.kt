package com.mine.minechat.core.workenv.tool

import com.mine.minechat.core.domain.tool.ToolCallContext
import com.mine.minechat.core.domain.workspace.ChangeAnchor
import com.mine.minechat.core.model.ToolResultContent
import com.mine.minechat.core.workenv.filecore.PathGuard
import com.mine.minechat.core.workenv.filecore.RootResolver
import java.io.File

private fun crossesLink(root: File, relative: String): Boolean {
    var current = root.toPath()
    for (segment in relative.split('/')) {
        current = current.resolve(segment)
        if (java.nio.file.Files.isSymbolicLink(current)) return true
    }
    return false
}

internal fun WorkEnvToolContext.modify(
    call: ToolCallContext, root: WorkEnvToolContext.Root.Ok, paths: List<RootResolver.Resolved>,
    content: String? = null, action: () -> ToolResultContent,
): ToolResultContent {
    val reply = call.replyId
    if (call.sessionId.isBlank() || reply.isNullOrBlank()) return action()
    fun untracked() = action().let { it.copy(text = it.text + "（不支持撤回）") }
    if (paths.any { it.root != root.dir }) return untracked()
    val relative = paths.map {
        val canonical = PathGuard.resolve(root.dir, it.rel) ?: return action()
        if (canonical == root.dir.canonicalFile) return action()
        val expected = File(root.dir, it.rel).toPath().normalize().toFile()
        if (canonical != expected || crossesLink(root.dir, it.rel)) return untracked()
        PathGuard.relativeTo(root.dir, canonical)
    }
    return engine.changes.record(ChangeAnchor(call.sessionId, reply), root.envId, root.envName, relative,
        content, call.replyParentId ?: call.userMessageId, call.regenerateId, ::untracked, action)
}

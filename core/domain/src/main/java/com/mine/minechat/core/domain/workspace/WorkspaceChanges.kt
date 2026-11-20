package com.mine.minechat.core.domain.workspace

/** A local message's durable link to the original workspace. Never parsed from model output. */
data class ChangeAnchor(val sessionId: String, val replyId: String)
data class ChangeRef(val anchor: ChangeAnchor, val changeSetId: String)
data class ChangeFile(
    val path: String,
    val previousPath: String? = null,
    val added: Int = 0,
    val removed: Int = 0,
    val kind: String = "text",
) {
    val countsAsFile: Boolean get() = kind == "text" || kind == "binary"
}
data class ChangeCard(
    val ref: ChangeRef,
    val workspace: String,
    val undone: Boolean,
    val deleted: Boolean,
    val files: List<ChangeFile>,
    val additions: Int = files.sumOf { it.added },
    val deletions: Int = files.sumOf { it.removed },
    val fileCount: Int = files.count { it.countsAsFile },
    val entryCount: Int = files.size,
)
interface WorkspaceChanges {
    suspend fun references(anchor: ChangeAnchor): List<ChangeRef>
    suspend fun markLinked(ref: ChangeRef)
    suspend fun recoverUnlinked(attach: suspend (ChangeRef, String?, String?, Long) -> Boolean)
    suspend fun cards(anchor: ChangeAnchor, limit: Int = Int.MAX_VALUE): List<ChangeCard>
    suspend fun page(ref: ChangeRef, offset: Int, limit: Int): List<ChangeFile>
    suspend fun detail(ref: ChangeRef, path: String): String
    /** Returns a user-readable conflict or failure. A null result means committed. */
    suspend fun undo(ref: ChangeRef): String?
    suspend fun sweep(isRetained: suspend (ChangeAnchor) -> Boolean)
}

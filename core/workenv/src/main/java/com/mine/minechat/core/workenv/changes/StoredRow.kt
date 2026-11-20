package com.mine.minechat.core.workenv.changes

import com.mine.minechat.core.domain.workspace.ChangeFile
import kotlinx.serialization.Serializable

@Serializable internal data class StoredRow(
    val path: String, val previous: String?, val added: Int, val removed: Int, val kind: String,
) {
    constructor(value: ChangeFile) : this(value.path, value.previousPath, value.added, value.removed, value.kind)
    fun toFile() = ChangeFile(path, previous, added, removed, kind)
}

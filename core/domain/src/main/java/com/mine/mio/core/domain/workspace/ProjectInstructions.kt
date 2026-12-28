package com.mine.mio.core.domain.workspace

data class WorkspaceInstructionNotice(val path: String, val reason: Reason) {
    enum class Reason { OVERRIDDEN, UNREADABLE, IMPORT_LIMIT }
}

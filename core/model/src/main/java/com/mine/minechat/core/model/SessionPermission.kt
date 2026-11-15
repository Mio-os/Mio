package com.mine.minechat.core.model

enum class SessionPermission { PLAN, GUARDED, FULL }

enum class ToolAccess { READ, WRITE, CHANGE, SHELL, NATIVE, ALWAYS_ASK, UNKNOWN }

data class SessionPermissionState(
    val mode: SessionPermission = SessionPermission.GUARDED,
    val challengeId: String? = null,
    val storage: SessionStorageAccess = SessionStorageAccess.NONE,
    val stopping: Boolean = false,
)

enum class SessionStorageAccess { NONE, SUBDIRECTORY, SHARED, SHARED_UNAVAILABLE }

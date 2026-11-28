package com.mine.mio.core.model

import kotlinx.serialization.Serializable

@Serializable
enum class SessionPermission { PLAN, GUARDED, FULL }

enum class ToolAccess { READ, WRITE, CHANGE, SHELL, NATIVE, ALWAYS_ASK, UNKNOWN }

@Serializable
data class SessionPermissionState(
    val mode: SessionPermission = SessionPermission.GUARDED,
    val challengeId: String? = null,
    val stopping: Boolean = false,
)

data class SessionPermissionRecords(
    val planned: Set<String> = emptySet(),
    val fullGrants: Map<String, String> = emptyMap(),
)

enum class SessionStorageAccess { NONE, SHARED, SHARED_UNAVAILABLE }

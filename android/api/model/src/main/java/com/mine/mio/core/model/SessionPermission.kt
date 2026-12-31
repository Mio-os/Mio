package com.mine.mio.core.model

import kotlinx.serialization.Serializable

@Serializable
enum class SessionPermission {
    PLAN, GUARDED, FULL;

    // 权限只收不放：永远取两者中更严格的档位（PLAN < GUARDED < FULL）。
    fun narrowWith(requested: SessionPermission?): SessionPermission =
        if (requested == null || requested.ordinal >= this.ordinal) this else requested

    companion object {
        fun parseOrNull(raw: String?): SessionPermission? = when (raw?.trim()?.lowercase()) {
            "plan" -> PLAN
            "guarded" -> GUARDED
            "full" -> FULL
            else -> null
        }
    }
}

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

package com.mine.mio.core.domain.tool

import com.mine.mio.core.model.SessionPermission
import com.mine.mio.core.model.SessionPermissionRecords
import com.mine.mio.core.model.SessionPermissionState
import com.mine.mio.core.model.SessionStorageAccess
import kotlinx.coroutines.flow.Flow

data class ApprovalRememberOption(
    val pattern: String,
    val label: String,
)

data class ToolApprovalRequest(
    val id: String,
    val sessionId: String,
    val toolName: String,
    val displayText: String,
    val rememberOption: ApprovalRememberOption? = null,
    val riskWarning: String? = null,
)

interface SessionPermissions {
    fun observe(sessionId: String): Flow<SessionPermissionState>
    suspend fun requestChange(sessionId: String, mode: SessionPermission)
    suspend fun confirmChange(sessionId: String, challengeId: String)
    suspend fun cancelChange(sessionId: String, challengeId: String)
    fun hasInteractionHost(sessionId: String): Boolean = false
    fun attachApprovalHost(sessionId: String): AutoCloseable
    fun pending(sessionId: String): Flow<List<ToolApprovalRequest>>
    fun resolve(sessionId: String, requestId: String, allow: Boolean, rememberPattern: String? = null)
}

interface SessionPermissionStore {
    val records: Flow<SessionPermissionRecords>
    suspend fun setPlanned(sessionId: String, planned: Boolean)
    suspend fun setFull(sessionId: String, grantId: String)
    suspend fun retainSessions(sessionIds: Set<String>)
}

data class PermissionEnvironment(
    val workspaceId: String = "",
    val storage: SessionStorageAccess = SessionStorageAccess.NONE,
    val externalPath: String = "",
    val nativeShell: Boolean = false,
    val bindingId: String = "",
    val workspacePath: String = "",
)

interface PermissionEnvironmentSource {
    fun observe(sessionId: String): Flow<PermissionEnvironment>
    suspend fun get(sessionId: String): PermissionEnvironment
    suspend fun getForRun(sessionId: String, config: com.mine.mio.core.model.SessionConfig?): PermissionEnvironment =
        get(sessionId)
}

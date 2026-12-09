package com.mine.mio.core.workenv

import com.mine.mio.core.domain.repository.SessionRepository
import com.mine.mio.core.domain.repository.AssistantRepository
import com.mine.mio.core.domain.tool.PermissionEnvironment
import com.mine.mio.core.domain.tool.PermissionEnvironmentSource
import com.mine.mio.core.model.SessionStorageAccess
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.transformLatest
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.withContext

internal class WorkEnvPermissionEnvironment(
    private val engine: WorkEnvEngine,
    private val sessions: SessionRepository,
    private val assistants: AssistantRepository,
) : PermissionEnvironmentSource {
    @OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
    override fun observe(sessionId: String) = combine(
        sessions.observeById(sessionId).distinctUntilChanged { old, new ->
            old?.config?.workspaceId == new?.config?.workspaceId &&
                old?.config?.workenvId == new?.config?.workenvId &&
                old?.config?.workspaceBindingId == new?.config?.workspaceBindingId && old?.assistantId == new?.assistantId
        },
        engine.store.changes,
    ) { _, _ -> get(sessionId) }.transformLatest { initial ->
        emit(initial)
        if (initial.workspaceId.isNotBlank() && engine.platformProfile.osName.equals("Android", ignoreCase = true)) {
            while (true) {
                delay(1_000)
                emit(get(sessionId))
            }
        }
    }.distinctUntilChanged().flowOn(Dispatchers.IO)

    override suspend fun get(sessionId: String): PermissionEnvironment = getForRun(sessionId, null)

    override suspend fun getForRun(sessionId: String, config: com.mine.mio.core.model.SessionConfig?): PermissionEnvironment =
        withContext(Dispatchers.IO) {
        if (sessionId.isBlank()) return@withContext PermissionEnvironment()
        val session = sessions.getById(sessionId) ?: return@withContext PermissionEnvironment()
        val effective = config ?: session.config ?: com.mine.mio.core.model.SessionConfig()
        engine.sessionPermissionEnvironment(effective.workspaceId, effective.workenvId, effective.workspaceBindingId)
    }
}

internal fun WorkEnvEngine.sessionPermissionEnvironment(
    workspaceId: String,
    workenvId: String,
    bindingId: String,
): PermissionEnvironment {
    val effectiveId = workspaceId.ifBlank { workenvId }
    if (effectiveId.isBlank()) return PermissionEnvironment(bindingId = bindingId)
    val resolved = resolveSessionRoots(workspaceId, workenvId) ?: return PermissionEnvironment(bindingId = bindingId)
    return resolved.permissionEnvironment(effectiveId).copy(bindingId = bindingId)
}

internal fun WorkEnvEngine.permissionEnvironment(id: String): PermissionEnvironment =
    roots(id)?.permissionEnvironment(id) ?: PermissionEnvironment()

internal fun WorkEnvEngine.Roots.permissionEnvironment(id: String): PermissionEnvironment {
    val storage = when {
        extension.global && external != null -> SessionStorageAccess.SHARED
        extension.global -> SessionStorageAccess.SHARED_UNAVAILABLE
        else -> SessionStorageAccess.NONE
    }
    return PermissionEnvironment(
        id, storage, external?.path.orEmpty(), extension.nativeShell, workspacePath = workspace.path,
    )
}

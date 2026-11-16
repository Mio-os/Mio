package com.mine.minechat.core.workenv

import com.mine.minechat.core.domain.repository.SessionRepository
import com.mine.minechat.core.domain.repository.AssistantRepository
import com.mine.minechat.core.domain.tool.PermissionEnvironment
import com.mine.minechat.core.domain.tool.PermissionEnvironmentSource
import com.mine.minechat.core.model.SessionStorageAccess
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
            old?.config?.workenvId == new?.config?.workenvId &&
                old?.config?.workspaceBindingId == new?.config?.workspaceBindingId && old?.assistantId == new?.assistantId
        },
        engine.store.changes,
    ) { _, _ -> get(sessionId) }.transformLatest { initial ->
        emit(initial)
        if (initial.workspaceId.isNotBlank() && engine.store.extensionFor(initial.workspaceId)?.global == true) {
            while (true) {
                delay(1_000)
                emit(get(sessionId))
            }
        }
    }.distinctUntilChanged().flowOn(Dispatchers.IO)

    override suspend fun get(sessionId: String): PermissionEnvironment = getForRun(sessionId, null)

    override suspend fun getForRun(sessionId: String, config: com.mine.minechat.core.model.SessionConfig?): PermissionEnvironment =
        withContext(Dispatchers.IO) {
        if (sessionId.isBlank()) return@withContext PermissionEnvironment()
        val session = sessions.getById(sessionId) ?: return@withContext PermissionEnvironment()
        val effective = config ?: session.config ?: assistants.assistantConfig(session.assistantId)
        engine.permissionEnvironment(effective.workenvId).copy(bindingId = effective.workspaceBindingId)
    }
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

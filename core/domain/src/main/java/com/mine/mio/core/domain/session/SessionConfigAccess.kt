package com.mine.mio.core.domain.session

import com.mine.mio.core.domain.ChatSelection
import com.mine.mio.core.domain.repository.ConfigRepository
import com.mine.mio.core.domain.repository.SessionRepository
import com.mine.mio.core.model.BUILTIN_PRESET_ID
import com.mine.mio.core.model.SessionConfig
import com.mine.mio.core.model.applySparsePatch
import com.mine.mio.core.model.diffAgainst
import com.mine.mio.core.model.toggleGroupBinding
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonObject

@Serializable
data class SessionConfigOwner(
    val sessionId: String?,
    val assistantId: String = "",
    val workspaceId: String = "",
)

/**
 * 三层配置访问入口（GLOBAL → WORKSPACE 稀疏覆写 → SESSION 创建即独立副本）：
 * - 已建会话（`sessionId != null`）：直接读写该会话独立物化快照，绝不倒改全局/工作区默认；
 * - 未落户新会话（`sessionId == null`）：读 = `Workspace[wsId].effective ⊕ 临时稀疏草稿`，写 = 仅写本地稀疏草稿，
 *   绝不静默污染 `GLOBAL`；显式调用 [promoteDraftToWorkspaceDefault] 才将草稿提升为当前工作区默认。
 */
class SessionConfigAccess(
    private val sessions: SessionRepository,
    private val configs: ConfigRepository,
    private val selection: ChatSelection? = null,
) {
    private fun resolveWorkspaceId(owner: SessionConfigOwner): String =
        owner.workspaceId.trim()
            .ifBlank { selection?.currentWorkspaceId?.value?.trim().orEmpty() }
            .ifBlank { "default" }

    private fun workspaceIdFlow(owner: SessionConfigOwner): Flow<String> {
        val explicit = owner.workspaceId.trim()
        if (explicit.isNotEmpty() || selection == null) {
            return flowOf(explicit.ifBlank { "default" })
        }
        return selection.currentWorkspaceId
            .map { it.trim().ifBlank { "default" } }
            .distinctUntilChanged()
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    fun observe(owner: SessionConfigOwner): Flow<SessionConfig?> {
        val sessionId = owner.sessionId
        if (sessionId == null) {
            return workspaceIdFlow(owner).flatMapLatest { wsId ->
                val wsFlow = configs.observeWorkspaceConfig(wsId).map { it.effective }
                val draftFlow = selection?.observeDraftPatch(wsId) ?: flowOf(JsonObject(emptyMap()))
                combine(wsFlow, draftFlow) { base, draft ->
                    base.applySparsePatch(draft).copy(workspaceId = wsId)
                }
            }
        }
        return sessions.observeById(sessionId).flatMapLatest { session ->
            when {
                session == null -> flowOf(null)
                session.config != null -> flowOf(session.config)
                else -> workspaceIdFlow(owner).flatMapLatest { wsId ->
                    configs.observeWorkspaceConfig(wsId).map { it.effective }
                }
            }
        }
    }

    /** 观察未落户新会话草稿相对当前工作区默认的稀疏差异键（已建会话恒为空对象）。 */
    @OptIn(ExperimentalCoroutinesApi::class)
    fun observeDraftPatch(owner: SessionConfigOwner): Flow<JsonObject> {
        if (owner.sessionId != null) return flowOf(JsonObject(emptyMap()))
        return workspaceIdFlow(owner).flatMapLatest { wsId ->
            selection?.observeDraftPatch(wsId) ?: flowOf(JsonObject(emptyMap()))
        }
    }

    private fun isNodeStillActive(expectedNodeId: String?): Boolean =
        selection == null || expectedNodeId == null || selection.activeNodeId.value == expectedNodeId

    suspend fun update(
        owner: SessionConfigOwner,
        expectedNodeId: String? = selection?.activeNodeId?.value,
        transform: (SessionConfig) -> SessionConfig,
    ) {
        if (!isNodeStillActive(expectedNodeId)) return
        val sessionId = owner.sessionId
        if (sessionId == null) {
            val wsId = resolveWorkspaceId(owner)
            val base = configs.workspaceConfig(wsId).effective.copy(workspaceId = wsId)
            if (!isNodeStillActive(expectedNodeId)) return
            val nodeKey = expectedNodeId ?: selection?.activeNodeId?.value.orEmpty()
            val currentDraft = selection?.draftPatch(wsId, nodeKey) ?: JsonObject(emptyMap())
            val current = base.applySparsePatch(currentDraft).copy(workspaceId = wsId)
            val next = transform(current).copy(workspaceId = wsId)
            if (next == current) return
            val diff = next.diffAgainst(base)
            if (!isNodeStillActive(expectedNodeId)) return
            selection?.setDraftPatch(wsId, diff, nodeKey)
            return
        }
        val session = sessions.getById(sessionId) ?: return
        if (!isNodeStillActive(expectedNodeId)) return
        val fallback = session.config ?: configs.workspaceConfig(resolveWorkspaceId(owner)).effective
        if (!isNodeStillActive(expectedNodeId)) return
        sessions.updateConfig(sessionId) { current -> transform(current ?: fallback) }
    }

    /** 一键将当前未落户新会话草稿提升为「当前工作区默认配置」（绝不触碰 GLOBAL 及其他工作区）。 */
    suspend fun promoteDraftToWorkspaceDefault(
        owner: SessionConfigOwner,
        expectedNodeId: String? = selection?.activeNodeId?.value,
    ): Boolean {
        if (owner.sessionId != null || !isNodeStillActive(expectedNodeId)) return false
        val wsId = resolveWorkspaceId(owner)
        val nodeKey = expectedNodeId ?: selection?.activeNodeId?.value.orEmpty()
        val draft = selection?.draftPatch(wsId, nodeKey) ?: return false
        val filtered = JsonObject(draft.filterKeys { it != "workspaceId" })
        if (filtered.isEmpty()) return false
        val saved = configs.updateWorkspaceConfig(wsId, filtered)
        if (!isNodeStillActive(expectedNodeId)) return false
        selection.clearDraftConfigOnly(wsId, nodeKey)
        if (selection.selectedSessionId.value == null &&
            selection.currentWorkspaceId.value.trim().ifBlank { "default" } == wsId
        ) {
            selection.syncAssistantForSession(saved.effective.defaultAssistantId)
        }
        return true
    }

    /** 重置当前草稿（清空草稿并同步回落工作区默认助手）或已建会话（拷贝所属工作区默认，保留 workspaceId）。 */
    suspend fun resetToWorkspaceDefault(
        owner: SessionConfigOwner,
        expectedNodeId: String? = selection?.activeNodeId?.value,
    ) {
        if (!isNodeStillActive(expectedNodeId)) return
        val sessionId = owner.sessionId
        if (sessionId == null) {
            val wsId = resolveWorkspaceId(owner)
            val nodeKey = expectedNodeId ?: selection?.activeNodeId?.value.orEmpty()
            selection?.clearDraft(wsId, nodeKey)
            val wsDefaultAssistant = configs.workspaceConfig(wsId).effective.defaultAssistantId
            if (!isNodeStillActive(expectedNodeId)) return
            if (selection != null && selection.selectedSessionId.value == null &&
                selection.currentWorkspaceId.value.trim().ifBlank { "default" } == wsId
            ) {
                selection.syncAssistantForSession(wsDefaultAssistant)
            }
            return
        }
        sessions.resetConfigToGlobal(sessionId)
    }

    suspend fun selectPreset(owner: SessionConfigOwner, id: String) =
        update(owner) { it.copy(presetId = id.trim().ifBlank { BUILTIN_PRESET_ID }) }
    suspend fun toggleRegex(owner: SessionConfigOwner, id: String) = update(owner) {
        it.copy(regexGroupIds = it.regexGroupIds.toggleGroupBinding(id, keepLast = true), regexEnabled = true)
    }
    suspend fun clearRegex(owner: SessionConfigOwner) = update(owner) { it.copy(regexGroupIds = emptyList()) }
    suspend fun setCompressModel(owner: SessionConfigOwner, id: String) = update(owner) { it.withCompressModel(id) }
    suspend fun setCompressPrecompactPercent(owner: SessionConfigOwner, percent: Int) =
        update(owner) { it.withCompressPrecompactPercent(percent) }
    suspend fun setCompressTrigger(owner: SessionConfigOwner, percent: Int) =
        update(owner) { it.withCompressTrigger(percent) }
    suspend fun setCompressKeep(owner: SessionConfigOwner, percent: Int) =
        update(owner) { it.withCompressKeep(percent) }
    suspend fun setCompressRatio(owner: SessionConfigOwner, ratio: Int) =
        update(owner) { it.withCompressRatio(ratio) }
    suspend fun setCompressParams(owner: SessionConfigOwner, ratio: Int, keep: Int) =
        update(owner) { it.withCompressParams(ratio, keep) }

    suspend fun setSandboxMode(owner: SessionConfigOwner, mode: String) =
        update(owner) { it.copy(sandboxMode = if (mode == "strict") "strict" else "off") }

    suspend fun setSandboxNetwork(owner: SessionConfigOwner, policy: String) =
        update(owner) { it.copy(sandboxNetwork = if (policy == "deny") "deny" else "inherit") }

    suspend fun setAutoCheckpoints(owner: SessionConfigOwner, enabled: Boolean) =
        update(owner) { it.copy(autoCheckpoints = enabled) }
}

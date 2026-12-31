package com.mine.mio.core.domain

import com.mine.mio.core.domain.repository.SelectionStore
import com.mine.mio.core.domain.repository.SessionRepository
import java.util.concurrent.ConcurrentHashMap
import com.mine.mio.core.model.SessionPermission
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject

// 应用级「当前选中」状态（模型/助手/会话）：内存真值 + DataStore 持久指针（重启恢复），供各 feature 消费。
// 构造期用 [SelectionStore.startupSnapshot] 同步预填三指针实现首帧即目标会话；一切写盘走 [SelectionWriter] 单队列串行执行。
class ChatSelection(
    private val store: SelectionStore,
    private val sessionRepo: SessionRepository,
) {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    private val _currentModelId = MutableStateFlow("")
    val currentModelId: StateFlow<String> = _currentModelId.asStateFlow()

    private val _currentAssistantId = MutableStateFlow("")
    val currentAssistantId: StateFlow<String> = _currentAssistantId.asStateFlow()

    private val _selectedSessionId = MutableStateFlow<String?>(null)
    val selectedSessionId: StateFlow<String?> = _selectedSessionId.asStateFlow()

    // 当前工作区 ID（"" = 日常 / 无绑定工作区）；新建会话 (+) 默认继承当前工作区。
    private val _currentWorkspaceId = MutableStateFlow("")
    val currentWorkspaceId: StateFlow<String> = _currentWorkspaceId.asStateFlow()

    // 节点热切换世代号：每次 reloadFrom 单调递增，供会话宿主与显示缓存清场，即便新旧节点同 sessionId 也能重装。
    private val _backendGeneration = MutableStateFlow(0L)
    val backendGeneration: StateFlow<Long> = _backendGeneration.asStateFlow()

    // 当前激活节点 ID（"local" 或远端节点 profile.id），作为视图态分桶与缓存作用域唯一真相。
    private val _activeNodeId = MutableStateFlow(com.mine.mio.core.domain.remote.LOCAL_SERVER_NODE_ID)
    val activeNodeId: StateFlow<String> = _activeNodeId.asStateFlow()

    // 未落户新会话稀疏草稿覆写，按 (nodeId, workspaceId) 严格隔离：
    // 绝不改写 GLOBAL 或 Workspace 默认；发送落库 / 显式新建会话 / 重置草稿后清空。
    private val _draftConfigPatches = MutableStateFlow<Map<Pair<String, String>, JsonObject>>(emptyMap())

    // 未落户新会话软配置初始权限（与 _draftConfigPatches 共享 (nodeId, workspaceId) 隔离域与清理生命周期，
    // 绝不落入 GLOBAL 或 Workspace 默认，仅作用于即将出生的这一个新会话）。
    private val _draftPermissions = MutableStateFlow<Map<Pair<String, String>, SessionPermission>>(emptyMap())

    private fun draftScopeKey(workspaceId: String, nodeId: String = _activeNodeId.value): Pair<String, String> =
        nodeId to workspaceId.trim().ifBlank { DEFAULT_WORKSPACE_ID }

    fun observeDraftPatch(workspaceId: String): Flow<JsonObject> =
        combine(_activeNodeId, _draftConfigPatches) { nodeId, map ->
            map[draftScopeKey(workspaceId, nodeId)] ?: JsonObject(emptyMap())
        }.distinctUntilChanged()

    fun draftPatch(workspaceId: String, nodeId: String = _activeNodeId.value): JsonObject =
        _draftConfigPatches.value[draftScopeKey(workspaceId, nodeId)] ?: JsonObject(emptyMap())

    fun setDraftPatch(workspaceId: String, patch: JsonObject, nodeId: String = _activeNodeId.value) {
        val key = draftScopeKey(workspaceId, nodeId)
        val cleaned = JsonObject(patch.filterValues { it !is JsonNull })
        val next = _draftConfigPatches.value.toMutableMap()
        if (cleaned.isEmpty()) next.remove(key) else next[key] = cleaned
        _draftConfigPatches.value = next
    }

    fun observeDraftPermission(workspaceId: String): Flow<SessionPermission> =
        combine(_activeNodeId, _draftPermissions) { nodeId, map ->
            map[draftScopeKey(workspaceId, nodeId)] ?: SessionPermission.GUARDED
        }.distinctUntilChanged()

    fun draftPermission(workspaceId: String, nodeId: String = _activeNodeId.value): SessionPermission =
        _draftPermissions.value[draftScopeKey(workspaceId, nodeId)] ?: SessionPermission.GUARDED

    fun setDraftPermission(workspaceId: String, mode: SessionPermission, nodeId: String = _activeNodeId.value) {
        val key = draftScopeKey(workspaceId, nodeId)
        val next = _draftPermissions.value.toMutableMap()
        if (mode == SessionPermission.GUARDED) next.remove(key) else next[key] = mode
        _draftPermissions.value = next
    }

    /** 仅清 Class A 配方草稿（供「设为工作区默认」调用，避免误清未发会话已选的软权限）。 */
    fun clearDraftConfigOnly(workspaceId: String, nodeId: String = _activeNodeId.value) {
        val key = draftScopeKey(workspaceId, nodeId)
        val current = _draftConfigPatches.value
        if (key in current) {
            _draftConfigPatches.value = current - key
        }
    }

    fun clearDraft(workspaceId: String, nodeId: String = _activeNodeId.value) {
        val key = draftScopeKey(workspaceId, nodeId)
        val current = _draftConfigPatches.value
        if (key in current) {
            _draftConfigPatches.value = current - key
        }
        val currentPerms = _draftPermissions.value
        if (key in currentPerms) {
            _draftPermissions.value = currentPerms - key
        }
    }

    // 首帧预填的会话指针：权威校验失效时只撤销此值
    private var primedSessionId: String? = null

    // 冷启动纠偏让位标志：用户显式选中（切会话/点会话/深链回跳）后，会话指针的权威回灌让位；助手指针不走本标志
    private var selectionTouched = false

    // 启动镜像或权威回填选中的会话。显式选中后，即便切回同一 id 也属于会话切换。
    fun isStartupSession(id: String): Boolean = !selectionTouched && _selectedSessionId.value == id

    // 助手预填猜测：构造期镜像预填的助手 id，可被权威值或用户显式选中纠偏取代
    private var primedAssistantId: String? = null

    // 按助手寄存「上次停留的会话」（内存态不落盘）：写点 = setSession，读点 = selectAssistant
    private val lastSessionByAssistant = ConcurrentHashMap<String, String>()

    // 落盘写者：选中态（内存真值）留本类、「落盘」归它，语义边界见 [SelectionWriter]
    private val writer = SelectionWriter(scope, store, sessionRepo) { assistantId, candidate ->
        if (lastSessionByAssistant.remove(assistantId, candidate) && _currentAssistantId.value == assistantId) {
            _selectedSessionId.compareAndSet(candidate, null)
        }
    }

    init {
        val snapshot = store.startupSnapshot()
        if (snapshot.modelId.isNotBlank()) _currentModelId.value = snapshot.modelId
        if (snapshot.assistantId.isNotBlank()) {
            _currentAssistantId.value = snapshot.assistantId
            primedAssistantId = snapshot.assistantId
        }
        // 会话预填受 restoreLastSession 开关门控
        if (snapshot.restoreLastSession && snapshot.sessionId.isNotBlank()) {
            _selectedSessionId.value = snapshot.sessionId
            primedSessionId = snapshot.sessionId
        }
    }

    fun selectModel(id: String) {
        _currentModelId.value = id
        writer.enqueue(SelectionWriter.Persist.Model(id))
    }

    fun selectWorkspace(workspaceId: String) {
        val next = workspaceId.trim()
        if (_currentWorkspaceId.value != next) {
            _currentWorkspaceId.value = next
        }
    }

    // 原子切换工作区与对应会话：保证 activeSessionId 要么为 null（属于该工作区的待发新会话），要么严格属于目标工作区，
    // 彻底杜绝「侧边栏在 WS2、主屏幕仍卡在 WS1 会话」的左右脑分裂态。
    fun switchWorkspace(workspaceId: String, sessionId: String?, assistantId: String = "") {
        val nextWs = workspaceId.trim()
        val nextSid = sessionId?.trim()?.takeIf { it.isNotEmpty() }
        val nextAssistant = if (nextSid == null) "" else assistantId.trim()
        val fromAssistant = _currentAssistantId.value
        if (fromAssistant.isNotBlank() && fromAssistant != nextAssistant) {
            lastSessionByAssistant[fromAssistant] = _selectedSessionId.value.orEmpty()
        }
        selectionTouched = true
        primedAssistantId = null
        primedSessionId = null
        _currentWorkspaceId.value = nextWs
        _currentAssistantId.value = nextAssistant
        _selectedSessionId.value = nextSid
        if (nextAssistant.isNotBlank()) {
            lastSessionByAssistant[nextAssistant] = nextSid.orEmpty()
        }
        writer.enqueue(SelectionWriter.Persist.AssistantAndSession(nextAssistant, nextSid.orEmpty()))
    }

    // 跟随当前会话同步挂载角色卡（不切换/清空当前会话；空串 = 未挂载）。
    fun syncAssistantForSession(assistantId: String) {
        val next = assistantId.trim()
        if (_currentAssistantId.value == next) return
        primedAssistantId = null
        _currentAssistantId.value = next
        writer.enqueue(SelectionWriter.Persist.Assistant(next, _selectedSessionId.value.orEmpty()))
    }

    // 切换助手：存旧取新——离开前寄存当前会话到旧助手，进入后恢复新助手上次停留的会话并一笔写盘
    fun selectAssistant(id: String) {
        val from = _currentAssistantId.value
        // 同助手重复点击零查询零写盘早退
        if (id == from) return
        selectionTouched = true
        primedAssistantId = null // 用户显式切换 = 意图取代预填猜测（见 restoreAssistant 判据②）
        if (from.isNotBlank()) lastSessionByAssistant[from] = _selectedSessionId.value.orEmpty()
        _currentAssistantId.value = id
        val candidate = lastSessionByAssistant[id].orEmpty()
        _selectedSessionId.value = candidate.ifBlank { null }
        writer.enqueue(SelectionWriter.Persist.Assistant(id, candidate))
    }

    fun selectSession(id: String) = setSession(id)

    // 深链专用：一次把挂载角色 + 会话切到位，一笔写盘（允许 assistantId 为空串＝未挂载角色卡）
    fun selectSessionInAssistant(assistantId: String, sessionId: String) {
        if (sessionId.isBlank()) return
        val normalizedAssistant = assistantId.trim()
        val from = _currentAssistantId.value
        if (from != normalizedAssistant) {
            if (from.isNotBlank()) lastSessionByAssistant[from] = _selectedSessionId.value.orEmpty()
            _currentAssistantId.value = normalizedAssistant
            primedAssistantId = null // 深链确定意图 = 取代预填猜测（见 restoreAssistant 判据③）
        }
        selectionTouched = true
        if (normalizedAssistant.isNotBlank()) lastSessionByAssistant[normalizedAssistant] = sessionId
        _selectedSessionId.value = sessionId
        writer.enqueue(SelectionWriter.Persist.AssistantAndSession(normalizedAssistant, sessionId))
    }

    // 清空当前会话选中（删除会话/新建聊天后调用），同时复位助手指针并清除旧助手寄存会话，避免切回旧助手时幽灵复活。
    fun clearSession() {
        val prevAssistant = _currentAssistantId.value
        if (prevAssistant.isNotBlank()) {
            lastSessionByAssistant.remove(prevAssistant)
        }
        selectionTouched = true
        primedAssistantId = null
        primedSessionId = null
        _selectedSessionId.value = null
        _currentAssistantId.value = ""
        writer.enqueue(SelectionWriter.Persist.AssistantAndSession("", ""))
    }

    // 会话选中唯一写入口（selectSession/restoreSession 共用）：内存指针 + 寄存表 + 持久指针一次写齐
    private fun setSession(id: String?, persist: Boolean = true) {
        if (persist) selectionTouched = true
        _selectedSessionId.value = id
        val assistant = _currentAssistantId.value
        if (assistant.isNotBlank()) lastSessionByAssistant[assistant] = id.orEmpty()
        if (!persist) return
        writer.enqueue(SelectionWriter.Persist.Session(id.orEmpty()))
    }

    // 启动灌入（仅 BootstrapService 调用）：把盘上权威值或首启兜底值灌进内存助手指针；用户显式意图或远端节点态不覆盖
    fun restoreAssistant(id: String) {
        if (_activeNodeId.value != com.mine.mio.core.domain.remote.LOCAL_SERVER_NODE_ID) return
        val current = _currentAssistantId.value
        if (current.isNotBlank() && current != primedAssistantId) return
        _currentAssistantId.value = id
        primedAssistantId = null
    }

    // 启动恢复专用（仅 BootstrapService）：只回灌内存会话 id，不回写 DataStore；远端节点态跳过
    fun restoreSession(id: String) {
        if (_activeNodeId.value != com.mine.mio.core.domain.remote.LOCAL_SERVER_NODE_ID) return
        if (selectionTouched) return
        setSession(id, persist = false)
    }

    // 启动纠偏专用（仅 BootstrapService）：预填助手在库中不存在（如清库后）时撤销回空，让兜底播种选中默认助手；用户已显式切换或远端节点态不动
    fun revokePrimedAssistant() {
        if (_activeNodeId.value != com.mine.mio.core.domain.remote.LOCAL_SERVER_NODE_ID) return
        val primed = primedAssistantId ?: return
        if (_currentAssistantId.value == primed) {
            _currentAssistantId.value = ""
            primedAssistantId = null
        }
    }

    // 启动纠偏专用（仅 BootstrapService）：预填指针失效时撤销回 null；用户已切到新会话或远端节点态不动
    fun revokePrimedSession() {
        if (_activeNodeId.value != com.mine.mio.core.domain.remote.LOCAL_SERVER_NODE_ID) return
        val primed = primedSessionId ?: return
        if (_selectedSessionId.value == primed) _selectedSessionId.value = null
    }

    // 远端/本机节点热切换专用：重置内存寄存表并载入目标节点的选中快照（不回写源节点持久指针）。
    fun reloadFrom(
        snapshot: com.mine.mio.core.model.StartupSnapshot,
        fallbackAssistantId: String = "",
        nodeId: String = _activeNodeId.value,
    ) {
        val normalizedNode = com.mine.mio.core.domain.remote.NodeStorageLayout.normalizeNodeId(nodeId)
        _activeNodeId.value = normalizedNode
        writer.enqueue(SelectionWriter.Persist.Reset)
        lastSessionByAssistant.clear()
        _draftConfigPatches.value = emptyMap()
        _draftPermissions.value = emptyMap()
        _currentWorkspaceId.value = ""
        selectionTouched = true
        primedAssistantId = null
        primedSessionId = null
        _currentModelId.value = snapshot.modelId
        val nextAssistant = snapshot.assistantId.ifBlank { fallbackAssistantId }
        _currentAssistantId.value = nextAssistant
        val nextSession = if (snapshot.restoreLastSession) snapshot.sessionId.ifBlank { null } else null
        _selectedSessionId.value = nextSession
        if (nextAssistant.isNotBlank() && nextSession != null) {
            lastSessionByAssistant[nextAssistant] = nextSession
        }
        _backendGeneration.value = _backendGeneration.value + 1L
    }

    private companion object {
        const val DEFAULT_WORKSPACE_ID = "default"
    }
}
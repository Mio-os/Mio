package com.mine.mio.feature.settings

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.mine.mio.core.domain.api.MioApi
import com.mine.mio.core.domain.coroutines.runSuspendCatching
import com.mine.mio.core.domain.remote.ServerNodesController
import com.mine.mio.core.model.NodeApiToken
import com.mine.mio.core.model.NodeAuthSession
import com.mine.mio.core.model.NodeAuthStatus
import com.mine.mio.core.model.NodeTotpSetup
import com.mine.mio.core.model.log.MineLog
import java.util.concurrent.atomic.AtomicLong
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

data class NodeSecurityUiState(
    val loading: Boolean = true,
    val busy: Boolean = false,
    val activeNodeId: String = "",
    val status: NodeAuthStatus? = null,
    val adminUnlocked: Boolean = false,
    val sessions: List<NodeAuthSession> = emptyList(),
    val tokens: List<NodeApiToken> = emptyList(),
    val createdTokenPlain: String? = null,
    val totpChallengeToken: String? = null,
    val totpPendingSetup: NodeTotpSetup? = null,
    val recoveryCodes: List<String> = emptyList(),
    val remainingRecoveryCodes: Int = 0,
    val unlockFormNonce: Int = 0,
    val totpFormNonce: Int = 0,
    val tokenFormNonce: Int = 0,
    val passwordFormNonce: Int = 0,
    val notice: String? = null,
    val error: String? = null,
) {
    fun clearedUnlockedData(
        loading: Boolean = this.loading,
        status: NodeAuthStatus? = this.status,
        notice: String? = null,
        error: String? = null,
        bumpAllFormNonces: Boolean = false,
    ): NodeSecurityUiState = copy(
        loading = loading,
        status = status,
        adminUnlocked = false,
        sessions = emptyList(),
        tokens = emptyList(),
        createdTokenPlain = null,
        totpChallengeToken = null,
        totpPendingSetup = null,
        recoveryCodes = emptyList(),
        remainingRecoveryCodes = 0,
        unlockFormNonce = if (bumpAllFormNonces) unlockFormNonce + 1 else unlockFormNonce,
        totpFormNonce = if (bumpAllFormNonces) totpFormNonce + 1 else totpFormNonce,
        tokenFormNonce = if (bumpAllFormNonces) tokenFormNonce + 1 else tokenFormNonce,
        passwordFormNonce = if (bumpAllFormNonces) passwordFormNonce + 1 else passwordFormNonce,
        notice = notice,
        error = error,
    )
}

class NodeSecurityViewModel(
    private val api: MioApi,
    private val serverNodes: ServerNodesController,
) : ViewModel() {

    private val _uiState = MutableStateFlow(NodeSecurityUiState())
    val uiState: StateFlow<NodeSecurityUiState> = _uiState.asStateFlow()

    private val nodeEpoch = AtomicLong(0L)
    private val mutationSeq = AtomicLong(0L)
    private var activeMutationJob: Job? = null
    private var activeRefreshJob: Job? = null

    init {
        viewModelScope.launch {
            serverNodes.activeState
                .map { it.activeNodeId }
                .distinctUntilChanged()
                .collectLatest { nodeId ->
                    val gen = nodeEpoch.incrementAndGet()
                    mutationSeq.incrementAndGet()
                    activeMutationJob?.cancel()
                    activeRefreshJob?.cancel()
                    _uiState.value = NodeSecurityUiState(loading = true, activeNodeId = nodeId)
                    val job = viewModelScope.launch { refreshInternal(gen) }
                    activeRefreshJob = job
                    job.join()
                }
        }
    }

    fun refresh() {
        val gen = nodeEpoch.get()
        activeRefreshJob?.cancel()
        activeRefreshJob = viewModelScope.launch { refreshInternal(gen) }
    }

    fun clearBanner() {
        _uiState.update { it.copy(notice = null, error = null) }
    }

    fun dismissCreatedToken() {
        _uiState.update { it.copy(createdTokenPlain = null) }
    }

    fun dismissRecoveryCodes() {
        _uiState.update { it.copy(recoveryCodes = emptyList()) }
    }

    fun cancelTotpChallenge() {
        _uiState.update { it.copy(totpChallengeToken = null, error = null) }
    }

    fun lockAdminSession() {
        val gen = nodeEpoch.get()
        mutationSeq.incrementAndGet()
        activeMutationJob?.cancel()
        activeRefreshJob?.cancel()
        _uiState.update {
            it.clearedUnlockedData(
                loading = false,
                notice = "已锁定安全中心会话",
                bumpAllFormNonces = true,
            ).copy(busy = false)
        }
        // 独立启动服务端注销任务（Main.immediate 首步即原子 pop 旧令牌），不随 activeRefreshJob 取消而中止 OkHttp 吊销请求
        val logoutJob = viewModelScope.launch {
            runSuspendCatching { api.system.nodeAuth.logoutAdminSession() }
                .onFailure { MineLog.w(TAG, "注销远端管理员会话异常", it) }
        }
        activeRefreshJob = viewModelScope.launch {
            logoutJob.join()
            if (nodeEpoch.get() != gen) return@launch
            refreshInternal(gen)
        }
    }

    fun setupAdmin(username: String, password: String, setupCode: String) {
        val u = username.trim()
        if (u.length < 2) {
            _uiState.update { it.copy(error = "用户名至少 2 位") }
            return
        }
        if (password.length < 8) {
            _uiState.update { it.copy(error = "管理员密码至少 8 位") }
            return
        }
        runMutation("初始化管理员失败") { gen ->
            try {
                val res = api.system.nodeAuth.setupAdmin(u, password, setupCode.trim())
                if (nodeEpoch.get() != gen) return@runMutation
                if (res.authenticated) {
                    loadUnlockedData(gen, notice = "管理员账号已初始化并解锁安全中心")
                    if (nodeEpoch.get() == gen) {
                        _uiState.update { it.copy(unlockFormNonce = it.unlockFormNonce + 1) }
                    }
                } else {
                    val refreshed = runSuspendCatching { api.system.nodeAuth.fetchStatus() }.getOrNull()
                    if (nodeEpoch.get() == gen) {
                        _uiState.update {
                            it.copy(
                                status = refreshed ?: it.status,
                                error = "初始化未完成，请重试",
                            )
                        }
                    }
                }
            } catch (c: CancellationException) {
                throw c
            } catch (e: Throwable) {
                val refreshed = runSuspendCatching { api.system.nodeAuth.fetchStatus() }.getOrNull()
                if (nodeEpoch.get() == gen && refreshed != null) {
                    _uiState.update { it.copy(status = refreshed) }
                }
                throw e
            }
        }
    }

    fun unlockAdmin(username: String, password: String) {
        val u = username.trim()
        if (u.isEmpty() || password.isEmpty()) {
            _uiState.update { it.copy(error = "请填写管理员用户名与密码") }
            return
        }
        runMutation("验证管理员身份失败") { gen ->
            val res = api.system.nodeAuth.openAdminSession(u, password)
            if (nodeEpoch.get() != gen) return@runMutation
            when {
                res.requiresTotp && !res.challengeToken.isNullOrBlank() -> {
                    _uiState.update {
                        it.copy(
                            totpChallengeToken = res.challengeToken,
                            unlockFormNonce = it.unlockFormNonce + 1,
                            notice = "请输入身份验证器 6 位动态码或应急恢复码",
                            error = null,
                        )
                    }
                }
                res.authenticated -> {
                    loadUnlockedData(gen, notice = "已解锁安全中心（15 分钟内有效）")
                    if (nodeEpoch.get() == gen) {
                        _uiState.update { it.copy(unlockFormNonce = it.unlockFormNonce + 1) }
                    }
                }
                else -> _uiState.update { it.copy(error = "用户名或密码不正确") }
            }
        }
    }

    fun verifyTotpChallenge(code: String) {
        val token = _uiState.value.totpChallengeToken ?: return
        if (code.isBlank()) {
            _uiState.update { it.copy(error = "请输入 6 位动态码或恢复码") }
            return
        }
        runMutation("二步验证失败") { gen ->
            val res = api.system.nodeAuth.verifyTotpLogin(token, code.trim())
            if (nodeEpoch.get() != gen) return@runMutation
            if (res.authenticated) {
                val hint = if (res.usedRecoveryCode) {
                    "已使用应急恢复码解锁安全中心，建议尽快检查剩余恢复码"
                } else {
                    "已通过二步验证并解锁安全中心"
                }
                _uiState.update { it.copy(totpChallengeToken = null) }
                loadUnlockedData(gen, notice = hint)
                if (nodeEpoch.get() == gen) {
                    _uiState.update { it.copy(unlockFormNonce = it.unlockFormNonce + 1) }
                }
            } else {
                _uiState.update { it.copy(error = "动态码无效或已过期") }
            }
        }
    }

    fun changePassword(currentPassword: String, newPassword: String, revokeOtherSessions: Boolean) {
        if (currentPassword.isEmpty() || newPassword.length < 8) {
            _uiState.update { it.copy(error = "请填写当前密码，且新密码至少 8 位") }
            return
        }
        runMutation("修改密码失败") { gen ->
            api.system.nodeAuth.changePassword(currentPassword, newPassword, revokeOtherSessions)
            if (nodeEpoch.get() != gen) return@runMutation
            _uiState.update { it.copy(passwordFormNonce = it.passwordFormNonce + 1) }
            loadUnlockedData(gen, notice = "管理员密码已更新")
        }
    }

    fun createApiToken(name: String, currentPassword: String, expiresInDays: Int?) {
        val cleanName = name.trim()
        if (cleanName.isEmpty() || currentPassword.isEmpty()) {
            _uiState.update { it.copy(error = "请填写设备名称并确认当前管理员密码") }
            return
        }
        runMutation("签发 API 令牌失败") { gen ->
            val created = api.system.nodeAuth.createApiToken(cleanName, currentPassword, expiresInDays)
            if (nodeEpoch.get() != gen) return@runMutation
            // 立即将一次性明文令牌与新建记录提交到 UI，绝不因后续列表刷新异常而永久丢失明文 PAT
            _uiState.update { cur ->
                val merged = listOf(created.item) + cur.tokens.filterNot { it.id == created.item.id }
                cur.copy(
                    tokens = merged,
                    createdTokenPlain = created.token,
                    tokenFormNonce = cur.tokenFormNonce + 1,
                    notice = "令牌「${created.item.name}」已签发，请立即复制保存（关闭后不可再查）",
                    error = null,
                )
            }
            val refreshed = runSuspendCatching { api.system.nodeAuth.listApiTokens() }
                .onFailure { MineLog.w(TAG, "签发 PAT 后刷新列表失败（已保留本地明文展示）", it) }
                .getOrNull()
            if (refreshed != null && nodeEpoch.get() == gen) {
                _uiState.update { it.copy(tokens = refreshed) }
            }
        }
    }

    fun revokeApiToken(id: String) {
        runMutation("吊销 API 令牌失败") { gen ->
            api.system.nodeAuth.revokeApiToken(id)
            val tokens = api.system.nodeAuth.listApiTokens()
            if (nodeEpoch.get() != gen) return@runMutation
            _uiState.update { it.copy(tokens = tokens, notice = "已吊销 API 连接令牌", error = null) }
        }
    }

    fun revokeSession(id: String) {
        val revokingCurrent = _uiState.value.sessions.any { it.id == id && it.current }
        runMutation("下线会话失败") { gen ->
            api.system.nodeAuth.revokeSession(id)
            if (nodeEpoch.get() != gen) return@runMutation
            if (revokingCurrent) {
                api.system.nodeAuth.clearAdminSession()
                _uiState.update {
                    it.clearedUnlockedData(
                        loading = false,
                        notice = "已退出当前管理员会话",
                        bumpAllFormNonces = true,
                    )
                }
                return@runMutation
            }
            val sessions = api.system.nodeAuth.listSessions()
            if (nodeEpoch.get() != gen) return@runMutation
            _uiState.update { it.copy(sessions = sessions, notice = "已下线指定网页会话", error = null) }
        }
    }

    fun revokeAllSessions() {
        runMutation("下线全部会话失败") { gen ->
            api.system.nodeAuth.revokeAllSessions()
            if (nodeEpoch.get() != gen) return@runMutation
            _uiState.update {
                it.clearedUnlockedData(
                    loading = false,
                    notice = "已强制下线全部已登录会话",
                    bumpAllFormNonces = true,
                )
            }
        }
    }

    fun beginTotpSetup(currentPassword: String) {
        if (currentPassword.isEmpty()) {
            _uiState.update { it.copy(error = "绑定二步验证前需输入当前管理员密码") }
            return
        }
        runMutation("生成二步验证二维码失败") { gen ->
            val setup = api.system.nodeAuth.beginTotpSetup(currentPassword)
            if (nodeEpoch.get() != gen) return@runMutation
            _uiState.update {
                it.copy(
                    totpPendingSetup = setup,
                    totpFormNonce = it.totpFormNonce + 1,
                    notice = "请使用身份验证器扫描二维码并输入 6 位动态码完成绑定",
                    error = null,
                )
            }
        }
    }

    fun enableTotp(code: String) {
        if (code.isBlank()) {
            _uiState.update { it.copy(error = "请输入验证器显示的 6 位动态码") }
            return
        }
        runMutation("启用二步验证失败") { gen ->
            val res = api.system.nodeAuth.enableTotp(code.trim())
            if (nodeEpoch.get() != gen) return@runMutation
            // 立即落位 8 组一次性恢复码与已启用状态，后续刷新走 best-effort 且绝不误清未抄录的恢复码
            _uiState.update { cur ->
                cur.copy(
                    status = cur.status?.copy(totpEnabled = true),
                    totpPendingSetup = null,
                    recoveryCodes = res.recoveryCodes,
                    remainingRecoveryCodes = res.recoveryCodes.size,
                    totpFormNonce = cur.totpFormNonce + 1,
                    notice = "二步验证（TOTP）已启用，请务必抄录保存 8 个应急恢复码",
                    error = null,
                )
            }
            runSuspendCatching { loadUnlockedData(gen, notice = null) }
                .onFailure { MineLog.w(TAG, "启用 TOTP 后顺带刷新安全中心失败（已保留 8 组恢复码）", it) }
        }
    }

    fun disableTotp(currentPassword: String, code: String) {
        if (currentPassword.isEmpty() || code.isBlank()) {
            _uiState.update { it.copy(error = "停用二步验证需填写管理员密码和动态码/恢复码") }
            return
        }
        runMutation("停用二步验证失败") { gen ->
            api.system.nodeAuth.disableTotp(currentPassword, code.trim())
            if (nodeEpoch.get() != gen) return@runMutation
            _uiState.update {
                it.copy(
                    status = it.status?.copy(totpEnabled = false),
                    totpPendingSetup = null,
                    recoveryCodes = emptyList(),
                    remainingRecoveryCodes = 0,
                    totpFormNonce = it.totpFormNonce + 1,
                )
            }
            runSuspendCatching { loadUnlockedData(gen, notice = "已停用二步验证") }
                .onFailure {
                    MineLog.w(TAG, "停用 TOTP 后刷新安全中心失败", it)
                    if (nodeEpoch.get() == gen) {
                        _uiState.update { cur -> cur.copy(notice = "已停用二步验证") }
                    }
                }
        }
    }

    fun regenerateRecoveryCodes(currentPassword: String, code: String) {
        if (currentPassword.isEmpty() || code.isBlank()) {
            _uiState.update { it.copy(error = "重置恢复码需填写管理员密码和当前 6 位动态码") }
            return
        }
        runMutation("重置应急恢复码失败") { gen ->
            val res = api.system.nodeAuth.regenerateRecoveryCodes(currentPassword, code.trim())
            if (nodeEpoch.get() != gen) return@runMutation
            _uiState.update {
                it.copy(
                    recoveryCodes = res.recoveryCodes,
                    remainingRecoveryCodes = res.remaining,
                    totpFormNonce = it.totpFormNonce + 1,
                    notice = "已作废旧恢复码并生成 8 个新恢复码，请妥善保存",
                    error = null,
                )
            }
        }
    }

    private suspend fun refreshInternal(gen: Long) {
        try {
            val status = api.system.nodeAuth.fetchStatus()
            if (nodeEpoch.get() != gen) return
            val unlocked = api.system.nodeAuth.hasAdminSession() &&
                status.principalKind == "admin_session" &&
                !status.setupRequired
            if (unlocked) {
                try {
                    loadUnlockedData(gen, notice = null, prefetchedStatus = status)
                } catch (c: CancellationException) {
                    throw c
                } catch (e: Throwable) {
                    if (nodeEpoch.get() != gen) return
                    MineLog.w(TAG, "加载已解锁安全数据失败", e)
                    if (!api.system.nodeAuth.hasAdminSession()) {
                        _uiState.update {
                            it.clearedUnlockedData(
                                loading = false,
                                status = status,
                                error = "管理员会话已过期，请重新验证",
                                bumpAllFormNonces = true,
                            )
                        }
                    } else {
                        _uiState.update {
                            it.copy(
                                loading = false,
                                status = status,
                                error = e.message?.takeIf { msg -> msg.isNotBlank() } ?: "读取安全中心明细失败",
                            )
                        }
                    }
                }
            } else {
                _uiState.update {
                    it.clearedUnlockedData(
                        loading = false,
                        status = status,
                        notice = it.notice,
                        error = null,
                    )
                }
            }
        } catch (c: CancellationException) {
            throw c
        } catch (e: Throwable) {
            if (nodeEpoch.get() != gen) return
            MineLog.w(TAG, "加载节点安全状态失败", e)
            _uiState.update {
                it.copy(
                    loading = false,
                    error = e.message?.takeIf { msg -> msg.isNotBlank() } ?: "无法读取当前节点安全状态",
                )
            }
        }
    }

    private suspend fun loadUnlockedData(
        gen: Long,
        notice: String?,
        prefetchedStatus: NodeAuthStatus? = null,
    ) {
        val status = prefetchedStatus ?: api.system.nodeAuth.fetchStatus()
        val sessions = api.system.nodeAuth.listSessions()
        val tokens = api.system.nodeAuth.listApiTokens()
        val totpRemaining = if (status.totpEnabled) {
            runSuspendCatching { api.system.nodeAuth.getTotpStatus().remaining }
                .onFailure { MineLog.w(TAG, "读取二步验证剩余恢复码数量失败", it) }
                .getOrDefault(0)
        } else {
            0
        }
        if (nodeEpoch.get() != gen) return
        _uiState.update {
            it.copy(
                loading = false,
                status = status,
                adminUnlocked = true,
                sessions = sessions,
                tokens = tokens,
                remainingRecoveryCodes = totpRemaining,
                notice = notice ?: it.notice,
                error = null,
            )
        }
    }

    private fun runMutation(fallbackError: String, block: suspend (gen: Long) -> Unit) {
        if (_uiState.value.busy) return
        val gen = nodeEpoch.get()
        val seq = mutationSeq.incrementAndGet()
        val wasUnlocked = _uiState.value.adminUnlocked
        // 取消在途旧 refresh 避免旧的未鉴权 GET /auth/status 完成后回写覆盖新解锁状态
        activeRefreshJob?.cancel()
        _uiState.update { it.copy(busy = true, error = null, notice = null) }
        activeMutationJob = viewModelScope.launch {
            try {
                block(gen)
            } catch (c: CancellationException) {
                throw c
            } catch (e: Throwable) {
                if (nodeEpoch.get() != gen || mutationSeq.get() != seq) return@launch
                MineLog.w(TAG, fallbackError, e)
                val msg = e.message?.takeIf { it.isNotBlank() } ?: fallbackError
                if (wasUnlocked && !api.system.nodeAuth.hasAdminSession()) {
                    _uiState.update {
                        it.clearedUnlockedData(
                            loading = false,
                            error = "管理员会话已过期，请重新验证",
                            bumpAllFormNonces = true,
                        )
                    }
                } else {
                    _uiState.update { it.copy(error = msg) }
                }
            } finally {
                if (nodeEpoch.get() == gen && mutationSeq.get() == seq) {
                    _uiState.update { it.copy(busy = false) }
                }
            }
        }
    }

    private companion object {
        const val TAG = "NodeSecurityVM"
    }
}

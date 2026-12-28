package com.mine.mio.feature.chat

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.ViewModelStore
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import com.mine.mio.core.designsystem.component.EmptyStateHint
import com.mine.mio.core.designsystem.component.LoadableContent
import com.mine.mio.core.designsystem.component.LocalNavForeground
import com.mine.mio.core.designsystem.component.MioCircularProgressIndicator
import com.mine.mio.core.domain.ChatSelection
import com.mine.mio.core.domain.api.MioApi
import com.mine.mio.core.domain.coroutines.runSuspendCatching
import com.mine.mio.core.model.ChatSession
import com.mine.mio.core.model.log.MineLog
import com.mine.mio.core.model.SessionConfig
import com.mine.mio.core.model.StartupSnapshot
import com.mine.mio.feature.chat.navigation.SessionConfigRoute
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.launch
import org.koin.compose.getKoin
import org.koin.compose.koinInject

// 子代理入口：直接复用主聊天页 ChatScreen，只为子代理会话建页面作用域的选中态与宿主
@Composable
fun SubagentChatScreen(
    subagentId: String,
    onBack: () -> Unit,
    onHomeClick: () -> Unit = {},
    // 配置盒整页路由 / 会话记忆整页路由（app 壳接线）；快照 = 点击瞬间生效配置（首帧兜底）
    onOpenSessionConfig: (SessionConfigRoute, SessionConfig?) -> Unit = { _, _ -> },
    onOpenSessionMemory: (String) -> Unit = {},
    onOpenSessionAutomation: ((String) -> Unit)? = null,
    onOpenSubagent: (String) -> Unit = {},
    onOpenTraceDetail: (String, com.mine.mio.core.domain.session.TraceRecord) -> Unit = { _, _ -> },
    browserPane: (@Composable (String, Modifier, (String) -> Unit, (Boolean) -> Unit) -> Unit)? = null,
) {
    val api: MioApi = koinInject()
    val sessions = api.chat.sessions
    val assistantRepo = api.chat.assistants
    val regexRepo = api.assets.regexes
    val globalSelection: ChatSelection = koinInject()
    val factories: ChatScopedHostFactory = koinInject()
    val koin = getKoin()
    val voiceProfiles = api.media.voiceProfiles
    val scope = rememberCoroutineScope()
    val isForeground = LocalNavForeground.current
    val boundNodeId = remember(subagentId) { globalSelection.activeNodeId.value }
    val currentNodeId by globalSelection.activeNodeId.collectAsState()

    LaunchedEffect(isForeground, currentNodeId, boundNodeId) {
        if (isForeground && currentNodeId != boundNodeId) onBack()
    }
    if (currentNodeId != boundNodeId) return

    val sessionLoad by produceState<Pair<Boolean, ChatSession?>>(false to null, subagentId, boundNodeId) {
        val loaded = runSuspendCatching { sessions.getById(subagentId) }
            .onFailure { MineLog.w("SubagentChat", "加载子代理会话失败: id=$subagentId", it) }
            .getOrNull()
        if (globalSelection.activeNodeId.value == boundNodeId) {
            value = true to loaded
        }
    }
    val (loaded, current) = sessionLoad
    if (!loaded) {
        LoadableContent(
            loaded = false,
            modifier = Modifier.fillMaxSize(),
            placeholder = { Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { MioCircularProgressIndicator() } },
        ) {}
        return
    }
    if (current == null) {
        EmptyStateHint("暂无", Modifier.fillMaxSize())
        return
    }

    // 页面作用域选中态：固定在本子代理会话，模型/助手只在本页内存变化不落全局
    val scopedSelection = remember(current.id, current.assistantId, current.modelId) {
        ChatSelection(
            store = ScopedSelectionStore(
                StartupSnapshot(
                    modelId = current.modelId.orEmpty(),
                    assistantId = current.assistantId,
                    sessionId = current.id,
                    restoreLastSession = true,
                ),
            ),
            sessionRepo = sessions,
        )
    }
    val scopedHost = remember(current.id, scopedSelection) { factories.create(current.id, scopedSelection) }
    val host = scopedHost.host
    if (current.dispatchedByAutomation) {
        val automation = api.automation.automations
        LaunchedEffect(current.id, host) {
            automation.observeExecutionError(current.id).distinctUntilChanged().collect { reason ->
                if (!reason.isNullOrBlank()) host.postErrorInternal(reason)
            }
        }
    }
    // 宿主是进程级缓存（按会话 getOrPut）：外派轮落库后重进本页仍是旧快照，进场补读一次时间线
    LaunchedEffect(current.id) { host.reloadDisplayed() }
    val activeSelection = scopedHost.selection
    val displayScripts = remember(activeSelection) {
        ChatDisplayScripts(activeSelection, assistantRepo, regexRepo, sessions, api.chat.config)
    }
    // 页面级 ViewModelStore 托管：退出子代理页时触发 onCleared()，取消 viewModelScope 内全部常驻协程，杜绝泄漏。
    val vmStore = remember(host, voiceProfiles, displayScripts) { ViewModelStore() }
    val viewModel = remember(vmStore) {
        val factory = object : ViewModelProvider.Factory {
            @Suppress("UNCHECKED_CAST")
            override fun <T : ViewModel> create(modelClass: Class<T>): T = ChatViewModel(
                host = host,
                speech = lazy { koin.get() },
                profiles = voiceProfiles,
                displayScripts = displayScripts,
            ) as T
        }
        ViewModelProvider(vmStore, factory)[ChatViewModel::class.java]
    }
    DisposableEffect(vmStore) {
        onDispose { vmStore.clear() }
    }

    ChatScreen(
        viewModel = viewModel,
        onHomeClick = onHomeClick,
        onOpenSessionConfig = onOpenSessionConfig,
        onOpenSessionMemory = onOpenSessionMemory,
        onOpenSessionAutomation = onOpenSessionAutomation,
        onOpenSubagent = onOpenSubagent,
        onOpenTraceDetail = onOpenTraceDetail,
        browserPane = browserPane,
        // 抽屉/新建不切本页 scoped selection，回全局入口并退出子代理页
        onSessionSelect = { id ->
            if (globalSelection.activeNodeId.value != boundNodeId) {
                onBack()
            } else {
                scope.launch {
                    runSuspendCatching { sessions.getById(id) }
                        .onSuccess { sess ->
                            if (globalSelection.activeNodeId.value == boundNodeId) {
                                sess?.let { globalSelection.selectSessionInAssistant(it.assistantId, it.id) }
                            }
                        }
                        .onFailure { err ->
                            MineLog.w("SubagentChat", "读取目标会话失败：$id", err)
                        }
                    onBack()
                }
            }
        },
        onNewChatClick = {
            if (globalSelection.activeNodeId.value == boundNodeId) {
                globalSelection.clearSession()
            }
            onBack()
        },
    )
}

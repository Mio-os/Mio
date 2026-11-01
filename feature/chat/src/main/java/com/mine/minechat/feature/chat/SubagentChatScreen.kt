package com.mine.minechat.feature.chat

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import com.mine.minechat.core.domain.ChatSelection
import com.mine.minechat.core.domain.repository.AssistantRepository
import com.mine.minechat.core.domain.repository.PresetRepository
import com.mine.minechat.core.domain.repository.RegexRepository
import com.mine.minechat.core.domain.repository.SessionRepository
import com.mine.minechat.core.domain.tool.TodoListStore
import com.mine.minechat.core.model.ChatSession
import com.mine.minechat.core.model.MemoryCategory
import com.mine.minechat.core.model.SessionConfig
import com.mine.minechat.core.model.StartupSnapshot
import com.mine.minechat.feature.chat.composer.TodoCard
import com.mine.minechat.feature.chat.composer.TodoViewModel
import kotlinx.coroutines.launch
import org.koin.compose.koinInject

/**
 * 子代理入口：**直接复用主聊天页 [ChatScreen]**，不再有第二套页面实现。
 *
 * 与主会话的差异只有入口与 session 上下文：这里为子代理会话建一份页面作用域的选中态与宿主，
 * 页面本身（顶栏/标题/输入栏/模型入口/抽屉/重生成/分页/换肤）全部走 ChatScreen 同一套。
 */
@Composable
fun SubagentChatScreen(
    subagentId: String,
    onBack: () -> Unit,
    onHomeClick: () -> Unit = {},
    onTavernBindingClick: (String) -> Unit = {},
    /** 工具页内容（配置弹窗内左滑进；app 薄壳注入，见 [ChatScreen] 同参）。 */
    sessionToolsContent: @Composable (Int, SessionConfig?) -> Unit = { _, _ -> },
    sessionMemoryPage: @Composable (onBack: () -> Unit, onOpenFile: (String, String, MemoryCategory) -> Unit) -> Unit = { _, _ -> },
    sessionMemoryEditPage: @Composable (String, MemoryCategory, String, () -> Unit) -> Unit = { _, _, _, _ -> },
    onOpenSubagent: (String) -> Unit = {},
) {
    val sessions: SessionRepository = koinInject()
    val assistantRepo: AssistantRepository = koinInject()
    val presetRepo: PresetRepository = koinInject()
    val regexRepo: RegexRepository = koinInject()
    val globalSelection: ChatSelection = koinInject()
    val factories: ChatScopedHostFactory = koinInject()
    val todoStore: TodoListStore = koinInject()
    val speech: com.mine.minechat.core.domain.voice.SpeechService = koinInject()
    val voiceProfiles: com.mine.minechat.core.domain.repository.VoiceProfilesRepository = koinInject()
    val scope = rememberCoroutineScope()

    val session by produceState<ChatSession?>(null, subagentId) {
        value = runCatching { sessions.getById(subagentId) }.getOrNull()
    }
    val current = session
    if (current == null) {
        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { CircularProgressIndicator() }
        return
    }

    // 页面作用域选中态：固定在本子代理会话；模型/助手只在本页内存变化，不落全局。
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
    val activeSelection = scopedHost.selection
    val viewModel = remember(host, speech, voiceProfiles) {
        ChatViewModel(host, speech = lazyOf(speech), profiles = voiceProfiles)
    }
    val displayScripts = remember(activeSelection) {
        ChatDisplayScripts(activeSelection, assistantRepo, presetRepo, regexRepo, sessions)
    }
    val todoViewModel = remember(activeSelection, todoStore) { TodoViewModel(activeSelection, todoStore) }

    ChatScreen(
        viewModel = viewModel,
        selection = activeSelection,
        chatDisplayScripts = displayScripts,
        onHomeClick = onHomeClick,
        onTavernBindingClick = onTavernBindingClick,
        sessionToolsContent = sessionToolsContent,
        sessionMemoryPage = sessionMemoryPage,
        sessionMemoryEditPage = sessionMemoryEditPage,
        onOpenSubagent = onOpenSubagent,
        // 抽屉/新建不切本页 scoped selection，而是回全局入口并退出子代理页
        onSessionSelect = { id ->
            scope.launch {
                sessions.getById(id)?.let { globalSelection.selectSessionInAssistant(it.assistantId, it.id) }
                onBack()
            }
        },
        onNewChatClick = {
            globalSelection.clearSession()
            onBack()
        },
        onModelSelect = { id ->
            activeSelection.selectModel(id)
            scope.launch { sessions.upsert(current.copy(modelId = id)) }
        },
        todoCard = { TodoCard(todoViewModel) },
    )
}
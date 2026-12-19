package com.mine.mio.feature.chat

import kotlinx.coroutines.launch
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.mine.mio.core.model.ChatMessagePart
import com.mine.mio.core.model.RunSource
import com.mine.mio.feature.chat.composer.onAddPastedText
import com.mine.mio.feature.chat.composer.onRemoveAttachment
import com.mine.mio.feature.chat.viewstate.SavedScrollStore
import com.mine.mio.feature.chat.notify.ChatGenerationNotifier
import com.mine.mio.core.audio.VoiceInputController
import com.mine.mio.core.audio.VoiceTranscriber
import com.mine.mio.core.domain.coroutines.runSuspendCatching
import com.mine.mio.core.domain.prompt.regex.DisplayMacroEvaluator
import com.mine.mio.core.model.log.MineLog
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow

// 聊天页门面：按 nav entry 创建、随页面销毁，只做转发——全部状态与编排在进程级单例 [ChatGenerationHost]，
// 故生成中真换页不中断生成、VM 重建后读到同一份 StateFlow。构造器 internal（参数是模块内实现细节）。
class ChatViewModel internal constructor(
    private val host: ChatGenerationHost,
    // 语音识别编排（Koin 注入，不经宿主）：语音输入是页面级交互（依赖权限与页面生命周期），放宿主会让「页面已销毁但仍在录音」成为可能。
    // 语音服务（Lazy）：构造要摸 cacheDir/tts 并拉起语音配置 DataStore，首次长按才解析。
    speech: Lazy<com.mine.mio.core.domain.voice.SpeechService>,
    profiles: com.mine.mio.core.domain.repository.VoiceProfilesRepository,
    private val displayScripts: ChatDisplayScripts? = null,
) : ViewModel() {
    // 当前显示会话的 UI 状态（= 基底 ⊕ 该会话在飞生成叠加，派生处见 [ChatGenerationHost.uiState]）。
    val uiState: StateFlow<ChatUiState> = host.uiState

    // 页面外壳汇总态（纯 Kotlin，收口全部仓库订阅与派生计算，流式吐字期间零重算）。
    internal val shellState: StateFlow<ChatScreenShellState> =
        createChatScreenShellState(host, viewModelScope, displayScripts, uiState)

    // 页面交互壳切片（不含 messages 正文与 versions，流式吐字期间零发射，避免顶栏/输入栏每帧陪跑重组）。
    internal val chromeState: StateFlow<ChatChromeState> =
        createChatChromeState(uiState, shellState, viewModelScope)

    // 显示端正则宏求值器（身份稳定单实例，由 ViewModel 协程同步刷新，绝不在 Compose 组合期写入）。
    internal val macroEvaluator = DisplayMacroEvaluator().also { evaluator ->
        bindDisplayMacroEvaluator(viewModelScope, evaluator, shellState, uiState)
    }

    init {
        com.mine.mio.feature.chat.pipeline.bindPresentationPipeline(
            scope = viewModelScope,
            pipeline = host.presentationPipeline,
            finalMarkdown = host.finalMarkdown,
            scaffoldCaches = host.scaffoldCaches,
            savedScrolls = host.sessionScrolls,
            uiState = uiState,
            shellState = shellState,
            macroEvaluator = macroEvaluator,
        )
    }

    // 语音输入编排（长按胶囊录音 → 松手识别 → 回填草稿）。lazy：首次长按才实例化；
    // 录音协程跑在 [viewModelScope]，页面销毁即取消（不遗留麦克风占用）。
    internal val voiceInput: VoiceInputController by lazy {
        VoiceInputController(
            recorder = com.mine.mio.core.audio.AudioRecorder(),
            transcriber = object : VoiceTranscriber {
                override suspend fun transcribe(
                    profile: com.mine.mio.core.model.VoiceProfile,
                    audio: ByteArray,
                    fileName: String,
                    language: String,
                ): String = speech.value.transcribe(
                    profile = profile, audio = audio, fileName = fileName, language = language,
                )
            },
            profiles = profiles,
            scope = viewModelScope,
        )
    }

    // 消息朗读编排（每条助手消息的「听」→ TTS → 分段播放）。控制器本身轻量无 I/O，
    // 底层 SpeechService 经 speechProvider 严格延迟到用户首次点击「听」时才解析（不击穿冷启动懒加载）。
    internal val ttsPlayback: com.mine.mio.core.audio.TtsPlaybackController by lazy {
        com.mine.mio.core.audio.TtsPlaybackController(
            profiles = profiles,
            speechProvider = { speech.value },
            player = com.mine.mio.core.audio.MediaPlayerSegmentPlayer(),
            scope = viewModelScope,
        )
    }

    // 错误事件总线：生成失败 / 缺模型 / 缺服务商等 → 底部 Snackbar（不进消息气泡）。
    val errorEvents: SharedFlow<String> = host.errorEvents

    // 聊天操作的轻提示。
    val noticeEvents: SharedFlow<String> = host.noticeEvents

    // 会话维度滚动位置记忆（寄存于宿主）：跨 Home 真换页的 pane dispose 存活，返回时按会话恢复；还落盘（只记最后所在会话）。
    val sessionScrolls: SavedScrollStore get() = host.sessionScrolls

    // 跨导航压栈保活的主体转场热快照缓存（随节点切换自动清场）。
    internal val scaffoldCaches get() = host.scaffoldCaches

    // 纯 Kotlin 内容加工管道成品流（由 ViewModel 协程主动驱动，UI 只读消费，切页/退桌面不断电）。
    internal val preparedPages: StateFlow<Map<String, com.mine.mio.feature.chat.pipeline.PreparedChatContent>>
        get() = host.presentationPipeline.pages

    internal val slashRegistry get() = host.slashRegistry
    internal val mediaRepo get() = host.mediaRepo
    internal val nodeFiles get() = host.nodeFiles

    // 生成通知器（进程级）：ChatScreen 只用它维护「页面在屏」——通知的收发判断全在通知器内，页面侧不写通知规则。
    internal val notifier: ChatGenerationNotifier get() = host.notifier

    fun onDraftChange(value: String) = host.onDraftChange(value)

    fun onBrowserTarget(target: String) {
        val instruction = "[Browser target: $target]"
        val draft = uiState.value.draft
        onDraftChange(listOf(draft.trimEnd(), instruction).filter(String::isNotBlank).joinToString("\n") + "\n")
    }

    // 把识别结果写进草稿（追加而不是覆盖——用户可能已打了一半字，覆盖会吃掉已打的字）。
    fun onVoiceResult(text: String) {
        val current = uiState.value.draft
        val merged = if (current.isBlank()) text else current + text
        host.onDraftChange(merged)
    }

    fun onAddAttachments(parts: List<ChatMessagePart>) = host.onAddAttachments(parts)

    // 超长粘贴 → 待发文件附件（>5 万字符，见 [com.mine.mio.feature.chat.composer.LargePasteThreshold]）。
    fun onAddPastedText(text: String) = host.onAddPastedText(text)

    fun onRemoveAttachment(index: Int) = host.onRemoveAttachment(index)
    fun onSendClick() = host.onSendClick()

    internal fun pendingOf(sessionId: String) = host.pendingOf(sessionId)

    // 撤回一条待发输入。
    internal fun onRemoveQueued(sessionId: String, id: String) = host.onRemoveQueued(sessionId, id)

    // 把一条待发补充到当前任务（下一个步边界生效）。
    internal fun onPromoteQueued(sessionId: String, id: String) = host.onPromoteQueued(sessionId, id)

    internal fun onStopAndSendPending(sessionId: String, expectedRunId: String, pendingId: String) =
        host.onStopAndSendPending(sessionId, expectedRunId, pendingId)

    // 修改一条待发输入：撤下队列、原文回填输入框（含附件）。
    internal fun onEditQueued(sessionId: String, id: String) {
        if (uiState.value.sessionId == sessionId) host.onEditQueued(id)
    }

    fun onRegenerate(messageId: String) = host.onRegenerate(messageId)

    // A2UI 卡片按钮回传（M2，方案档案 D7 收口）：action 文本 → 程序化一轮（EXTERNAL 源——
    // 非用户键入但用户可见可追溯；生成中内核排队，本轮收口后消费）。空会话无卡可点，静默返回。
    fun onA2uiAction(text: String) {
        val sessionId = uiState.value.sessionId ?: return
        host.launchInternal {
            runSuspendCatching { host.commands.submitCard(sessionId, text) }
                .onFailure { err ->
                    MineLog.w("ChatViewModel", "提交 A2UI 卡片动作失败: sessionId=$sessionId", err)
                    host.postErrorInternal(err.message ?: "提交卡片操作失败")
                }
        }
    }

    fun onSwipeVersion(messageId: String, delta: Int) = host.onSwipeVersion(messageId, delta)

    fun onDeleteMessage(messageId: String) = host.onDeleteMessage(messageId)

    fun onEditMessage(messageId: String, newText: String) = host.onEditMessage(messageId, newText)

    fun onUnfoldSummary(summaryId: String) = host.onUnfoldSummary(summaryId)

    // 拼接更早一页（分页）：顶部预取上升沿 / 「正在加载更早」浮条共用入口，语义见 [ChatSessionManager.loadOlder]。
    fun onLoadPage(older: Boolean) = host.onLoadPage(older)
    fun onWarmPages(older: Boolean) = host.sessions.warmPages(older)
    fun onJumpToLatest() = host.scope.launch {
        runSuspendCatching { host.sessions.jumpToLatest() }
            .onFailure { err ->
                MineLog.w("ChatViewModel", "跳转到最新消息失败", err)
                host.postErrorInternal(err.message ?: "跳转到最新消息失败")
            }
    }

    // 选择模型：会话级权威（已建会话写 `session.model_id`，新聊天态写助手出厂值）。
    fun onModelSelect(modelId: String) = host.onModelSelect(modelId)

    // 思考档位切换：写当前模型的 `thinking_config`（会话/助手不持有副本）。
    fun onThinkingLevelSelect(index: Int) = host.onThinkingLevelSelect(index)

    fun onCompressNow(sessionId: String?) = host.onCompressNow(sessionId)

    internal fun reloadDisplayed() = host.reloadDisplayed()

    fun prefetchSession(id: String) = host.prefetchSession(id, displayScripts)

    fun onSessionSelect(id: String) = host.onSessionSelect(id)

    fun onNewChat() = host.onNewChat()

    fun onMountAssistant(assistantId: String?) = host.onMountAssistant(assistantId)

    fun onCancelGenerate() = host.onCancelGenerate()

    internal fun setStreamScrollPaused(paused: Boolean) = host.store.setScrollPaused(paused)
}

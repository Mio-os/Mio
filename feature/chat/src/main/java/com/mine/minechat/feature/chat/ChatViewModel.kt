package com.mine.minechat.feature.chat

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.mine.minechat.core.model.ChatMessagePart
import com.mine.minechat.feature.chat.composer.onAddPastedText
import com.mine.minechat.feature.chat.composer.onRemoveAttachment
import com.mine.minechat.feature.chat.message.SavedScrollStore
import com.mine.minechat.feature.chat.notify.ChatGenerationNotifier
import com.mine.minechat.feature.chat.voice.VoiceInputController
import com.mine.minechat.feature.chat.voice.VoiceTranscriber
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow

/**
 * 聊天页门面。
 *
 * 本类**按 nav entry 创建、随页面销毁**，只做转发，不持任何生成态、不起任何协程——
 * 全部状态与编排在进程级单例 [ChatGenerationHost] 里（见其 KDoc）。这样：
 *  - 生成中进 Home 真换页（nav3 SinglePane 换出 chat 场景、本 VM `onCleared`）不再中断生成；
 *  - VM 重建后读到的仍是同一份 StateFlow，流式气泡一字不丢（无「重读 DB + 重放」重连路径）。
 *
 * 第 0 期为 nav3「VM 是否跨 pane dispose 保留」埋的 `onCleared` 承重探针，已按计划于 Phase 3 收尾删除
 * （生成态与缓存全部进程级后，VM 存亡不再影响任何功能，探针失去意义）。故本类现无任何覆写方法。
 *
 * 构造器 `internal`：参数类型 [ChatGenerationHost] 是模块内单例（feature 内部实现细节），
 * 不以公开构造器对外暴露；装配在 `di/ChatModule.kt`（同模块，可见性无碍）。
 * [ChatScreen] 的引用面（`uiState` / `errorEvents` / `noticeEvents` / `sessionScrolls` / 13 个入口）
 * 与整改前逐字一致。
 */
class ChatViewModel internal constructor(
    private val host: ChatGenerationHost,
    /**
     * 语音识别编排（由 Koin 注入，**不经过宿主**）。
     *
     * 为什么不放宿主：`ChatGenerationHost` 已顶到 300 行硬门，且语音输入是**页面级交互**
     * （依赖权限与页面生命周期）——放进程级宿主会让「页面已销毁但仍在录音」成为可能。
     */
    /**
     * 语音服务（**Lazy**，P1-1）：构造它要摸 cacheDir/tts 并拉起语音配置 DataStore——
     * 若按值注入，Koin 在 VM 构造时就会解析（聊天页进场即付）。首次长按才 `.value` 取。
     */
    speech: Lazy<com.mine.minechat.core.domain.voice.SpeechService>,
    profiles: com.mine.minechat.core.domain.repository.VoiceProfilesRepository,
) : ViewModel() {

    /**
     * 语音输入编排（长按胶囊录音 → 松手识别 → 回填草稿）。
     *
     * **lazy**：`SpeechService` 会拉起语音配置 DataStore 与 ASR 客户端，冷启动不该为它付代价；
     * 首次长按才实例化。录音协程跑在 [viewModelScope]，页面销毁即取消（不会遗留麦克风占用）。
     */
    internal val voiceInput: VoiceInputController by lazy {
        VoiceInputController(
            recorder = com.mine.minechat.core.audio.AudioRecorder(),
            transcriber = object : VoiceTranscriber {
                override suspend fun transcribe(
                    profile: com.mine.minechat.core.model.VoiceProfile,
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

    /** 当前显示会话的 UI 状态（= 基底 ⊕ 该会话在飞生成叠加，派生处见 [ChatGenerationHost.uiState]）。 */
    val uiState: StateFlow<ChatUiState> = host.uiState

    /**
     * 消息朗读编排（2026-11-04：末条消息操作行「听」→ TTS → 分段播放）。
     * lazy 同 [voiceInput]：首次点听才实例化，冷启动不付代价。
     */
    internal val ttsPlayback: com.mine.minechat.feature.chat.voice.TtsPlaybackController by lazy {
        com.mine.minechat.feature.chat.voice.TtsPlaybackController(
            profiles = profiles,
            speech = speech.value,
            player = com.mine.minechat.feature.chat.voice.MediaPlayerSegmentPlayer(),
            scope = viewModelScope,
        )
    }

    /** 错误事件总线：生成失败 / 缺模型 / 缺服务商等 → 底部 Snackbar（不进消息气泡）。 */
    val errorEvents: SharedFlow<String> = host.errorEvents

    /** 轻提示事件总线：通用「未实现」占位文案 → 底部 Snackbar（长按胶囊已改语音输入，不再走这里）。 */
    val noticeEvents: SharedFlow<String> = host.noticeEvents

    /**
     * 会话维度滚动位置记忆（寄存于宿主，与草稿同域）：跨 Home 真换页的 pane dispose 存活，返回时按会话恢复；
     * **Phase 3 起还会落盘**（只记最后所在会话，杀进程后重启仍停原位）。
     */
    val sessionScrolls: SavedScrollStore get() = host.sessionScrolls

    /**
     * 生成通知器（进程级，Phase 2）：ChatScreen 只用它维护「页面在屏」——通知的收发判断（前台 / 在屏 /
     * 当前会话三重抑制、5s 宽限、点击深链）全在通知器内，页面侧不写任何通知规则。
     * `internal`：类型是模块内实现细节，不对外暴露（ChatScreen 同模块可见）。
     */
    internal val notifier: ChatGenerationNotifier get() = host.notifier

    fun onDraftChange(value: String) = host.onDraftChange(value)

    /**
     * 把识别结果写进草稿（**追加**而不是覆盖）。
     *
     * 追加的理由：用户可能已经打了一半字再说一句，覆盖会把已打的字吃掉。
     * 若是空草稿则等价于直接填。
     */
    fun onVoiceResult(text: String) {
        val current = uiState.value.draft
        val merged = if (current.isBlank()) text else current + text
        host.onDraftChange(merged)
    }

    fun onAddAttachments(parts: List<ChatMessagePart>) = host.onAddAttachments(parts)

    /** 超长粘贴 → 待发文件附件（>5 万字符，见 [com.mine.minechat.feature.chat.composer.LargePasteThreshold]）。 */
    fun onAddPastedText(text: String) = host.onAddPastedText(text)

    fun onRemoveAttachment(index: Int) = host.onRemoveAttachment(index)
    fun onSendClick() = host.onSendClick()

    /** 生成中发送 = 排队：本轮完整收口后发出。 */
    fun onQueueNextTurn() = host.onQueueNextTurn()

    /** 排队档快照（输入框上方栏）；null = 没有在飞循环。 */
    fun queuedOf(sessionId: String?): kotlinx.coroutines.flow.StateFlow<List<com.mine.minechat.core.agent.InboxTurn>>? =
        host.queuedOf(sessionId)

    /** 立即档快照（已就绪、下一步生效）；null = 没有在飞循环。 */
    fun readyOf(sessionId: String?): kotlinx.coroutines.flow.StateFlow<List<com.mine.minechat.core.agent.InboxSteer>>? =
        host.readyOf(sessionId)

    /** 撤回一条待发输入。 */
    fun onRemoveQueued(id: String) = host.onRemoveQueued(uiState.value.sessionId, id)

    /** 把排队项升级为立即插话（当前轮下一个步边界生效）。 */
    fun onPromoteQueued(id: String) = host.onPromoteQueued(uiState.value.sessionId, id)

    /** 修改一条待发输入：撤下队列、原文回填输入框（含附件）。 */
    fun onEditQueued(id: String) = host.onEditQueued(id)

    fun onRegenerate(messageId: String) = host.onRegenerate(messageId)

    fun onSwipeVersion(messageId: String, delta: Int) = host.onSwipeVersion(messageId, delta)

    fun onDeleteMessage(messageId: String) = host.onDeleteMessage(messageId)

    fun onEditMessage(messageId: String, newText: String) = host.onEditMessage(messageId, newText)

    /** 拼接更早一页（阶段 5 分页）：顶部预取上升沿 / 「正在加载更早」浮条共用入口，语义见 [ChatSessionManager.loadOlder]。 */
    fun onLoadOlder() = host.onLoadOlder()

    /** 选择模型：会话级权威（已建会话写 `session.model_id`，新聊天态写助手出厂值）。 */
    fun onModelSelect(modelId: String) = host.onModelSelect(modelId)

    /** 思考档位切换：写当前模型的 `thinking_config`（会话/助手不持有副本）。 */
    fun onThinkingLevelSelect(index: Int) = host.onThinkingLevelSelect(index)

    fun onCompressParamsChange(ratio: Int, keepPercent: Int) =
        host.onCompressParamsChange(ratio, keepPercent)

    /** 压缩模型直切（配置弹窗「模型」分区）：空串 = 解绑（回落聊天模型）。 */
    fun onCompressModelChange(modelId: String) = host.onCompressModelChange(modelId)

    /** 采样（温度 / Top-p）直切：null = 关闭（该键不进请求体）；分流写见宿主。 */
    fun onSamplingChange(temperature: Float?, topP: Float?) = host.onSamplingChange(temperature, topP)

    fun onCompressNow() = host.onCompressNow()

    fun onSessionSelect(id: String) = host.onSessionSelect(id)

    fun onNewChat() = host.onNewChat()

    fun onCancelGenerate() = host.onCancelGenerate()

    /** 通用占位（保留给后续未实现入口；输入区胶囊已不消费它——长按 = 语音输入）。 */
    fun onDevelopStub() = host.onDevelopStub()
}
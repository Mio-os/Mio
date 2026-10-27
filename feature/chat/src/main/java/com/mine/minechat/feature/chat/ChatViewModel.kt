package com.mine.minechat.feature.chat

import androidx.lifecycle.ViewModel
import com.mine.minechat.core.model.ChatMessagePart
import com.mine.minechat.core.model.ThinkingConfig
import com.mine.minechat.feature.chat.composer.onAddPastedText
import com.mine.minechat.feature.chat.composer.onRemoveAttachment
import com.mine.minechat.feature.chat.message.SavedScrollStore
import com.mine.minechat.feature.chat.notify.ChatGenerationNotifier
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow

/**
 * 聊天页门面（2026-09-25 进程级保活整改，用户裁定「进程内保活，对齐 MR」）。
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
class ChatViewModel internal constructor(private val host: ChatGenerationHost) : ViewModel() {

    /** 当前显示会话的 UI 状态（= 基底 ⊕ 该会话在飞生成叠加，派生处见 [ChatGenerationHost.uiState]）。 */
    val uiState: StateFlow<ChatUiState> = host.uiState

    /** 错误事件总线：生成失败 / 缺模型 / 缺服务商等 → 底部 Snackbar（不进消息气泡，对齐 MR）。 */
    val errorEvents: SharedFlow<String> = host.errorEvents

    /** 轻提示事件总线：尚未实现的功能占位（双击/长按输入区胶囊）→ 底部 Snackbar。 */
    val noticeEvents: SharedFlow<String> = host.noticeEvents

    /**
     * 会话维度滚动位置记忆（寄存于宿主，与草稿同域）：跨 Home 真换页的 pane dispose 存活，返回时按会话恢复；
     * **2026-09-25 Phase 3 起还会落盘**（只记最后所在会话，杀进程后重启仍停原位）。
     */
    val sessionScrolls: SavedScrollStore get() = host.sessionScrolls

    /**
     * 生成通知器（进程级，Phase 2）：ChatScreen 只用它维护「页面在屏」——通知的收发判断（前台 / 在屏 /
     * 当前会话三重抑制、5s 宽限、点击深链）全在通知器内，页面侧不写任何通知规则。
     * `internal`：类型是模块内实现细节，不对外暴露（ChatScreen 同模块可见）。
     */
    internal val notifier: ChatGenerationNotifier get() = host.notifier

    fun onDraftChange(value: String) = host.onDraftChange(value)

    fun onAddAttachments(parts: List<ChatMessagePart>) = host.onAddAttachments(parts)

    /** 超长粘贴 → 待发文件附件（>5 万字符，见 [com.mine.minechat.feature.chat.composer.LargePasteThreshold]）。 */
    fun onAddPastedText(text: String) = host.onAddPastedText(text)

    fun onRemoveAttachment(index: Int) = host.onRemoveAttachment(index)
    fun onSendClick() = host.onSendClick()

    fun onRegenerate(messageId: String) = host.onRegenerate(messageId)

    fun onSwipeVersion(messageId: String, delta: Int) = host.onSwipeVersion(messageId, delta)

    fun onDeleteMessage(messageId: String) = host.onDeleteMessage(messageId)

    fun onEditMessage(messageId: String, newText: String) = host.onEditMessage(messageId, newText)

    /** 拼接更早一页（阶段 5 分页）：顶部预取上升沿 / 「正在加载更早」浮条共用入口，语义见 [ChatSessionManager.loadOlder]。 */
    fun onLoadOlder() = host.onLoadOlder()

    fun onThinkingLevelSelect(index: Int) = host.onThinkingLevelSelect(index)

    /** 「思考」详情页整包编辑（模板 / 档位表 / 选中位）：分流写同档位直切，见宿主。 */
    fun onThinkingConfigChange(next: ThinkingConfig) = host.onThinkingConfigChange(next)

    /** 选择模型：会话级权威（已建会话写 `session.model_id`，新聊天态写助手出厂值）。 */
    fun onModelSelect(modelId: String) = host.onModelSelect(modelId)

    fun onCompressParamsChange(targetTokens: Int, keepPercent: Int) =
        host.onCompressParamsChange(targetTokens, keepPercent)

    /** 压缩模型直切（配置弹窗「模型」分区）：空串 = 解绑（回落聊天模型）。 */
    fun onCompressModelChange(modelId: String) = host.onCompressModelChange(modelId)

    /** 采样（温度 / Top-p）直切：null = 关闭（该键不进请求体）；分流写见宿主。 */
    fun onSamplingChange(temperature: Float?, topP: Float?) = host.onSamplingChange(temperature, topP)

    fun onCompressNow() = host.onCompressNow()

    fun onSessionSelect(id: String) = host.onSessionSelect(id)

    fun onNewChat() = host.onNewChat()

    fun onCancelGenerate() = host.onCancelGenerate()

    fun onDevelopStub() = host.onDevelopStub()
}
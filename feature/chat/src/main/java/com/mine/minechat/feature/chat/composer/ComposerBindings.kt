package com.mine.minechat.feature.chat.composer

import androidx.compose.runtime.Composable
import com.mine.minechat.core.model.ChatMessagePart
import com.mine.minechat.core.model.SessionConfig
import com.mine.minechat.core.model.ThinkingConfig
import com.mine.minechat.feature.chat.voice.VoiceInputState
import dev.chrisbanes.haze.HazeState
import kotlinx.coroutines.flow.StateFlow

/**
 * [ComposerBar] 及其附件弹窗配置区的「一次性捆绑包」（④ B批拆包；自
 * `ComposerBar.kt` 拆出守单 .kt 300 行硬门）：ChatScreen 层装配的 composer 专属回调/配置整体打包
 * （ChatScaffoldContent 签名 30 参 → 13 参），构造与消费各一处、中间层零拆包转发。
 * 会话状态（draft/attachments/generating/awaitingFirstToken）不入包——随 uiState 逐参下发，包只装「接线」。
 */
data class ComposerBindings(
    val modelName: String = "",
    val hazeState: HazeState? = null,
    /** 毛玻璃效果（全局一闸，与消息侧玻璃同开关；原输入框独立开关已归一） */
    val glassBlur: Boolean = false,
    val messageAnimation: Boolean = false,
    /** 当前模型级思考配置（模型页拥有；聊天面板只读展示）。 */
    val thinking: ThinkingConfig = ThinkingConfig(),
    /**
     * 输入栏胶囊外沿上下文环的数据（最后一轮真实 usage + 生效窗口；见 [ContextRingData]）。
     * 自发送按钮迁到胶囊那条 1dp 缝上（无轨道、顺时针、只填已用比例）。
     * null = 不画环（未选模型 / 窗口未知）；生成中由 [ComposerBar] 统一让位给四色生成描边。
     */
    val contextRing: ContextRingData? = null,
    val onSendClick: () -> Unit = {},
    /** 生成中「插话」（steer）：进当前回合，不落库成用户消息。 */
    val onSteerClick: () -> Unit = {},
    /** 撤回刚插入、尚未被消费的插话（草稿/附件回到输入框）。 */
    val onUndoSteer: () -> Unit = {},
    /** true = 有可撤回的插话 ⇒ 按钮显示「↓ 取消插话」。 */
    val steerUndoable: Boolean = false,
    /** 生成中「排到下一条」（followup）：本回合收口后自动开新一轮，正常落库。 */
    val onQueueNextTurn: () -> Unit = {},
    val onCancelGenerate: () -> Unit = {},
    val onPillDoubleClick: () -> Unit = {},
    val onPillLongClick: () -> Unit = {},
    /**
     * 长按后**抬手**（语音输入：松手即停止录音）。
     *
     * 与 [onPillLongClick] 成对：前者 = 按满阈值开始录，后者 = 松手结束并送去识别。
     * 默认空实现，既有调用方零改动。
     */
    val onPillLongPressEnd: () -> Unit = {},
    /**
     * 语音输入状态（长按录音的起停/识别态）与实时响度（0..1）。
     * null = 该页不启用语音（只读页等）；胶囊在 [VoiceInputPhase.Recording] 期间
     * 以 [pillAmplitude] 为数据源画波形曲线（见 `ComposerPillWaveform`）。
     */
    val voiceState: StateFlow<VoiceInputState>? = null,
    val pillAmplitude: StateFlow<Float>? = null,
    val onDraftChange: (String) -> Unit = {},
    val onAddAttachments: (List<ChatMessagePart>) -> Unit = {},
    /**
     * 超长粘贴（单次插入 > [LargePasteThreshold] 字符）→ 由宿主持落盘成文件附件（见
     * `ChatGenerationHost.onAddPastedText`）。**null = 不转换**（只读页/子代理页不启用该行为）。
     */
    val onLargePaste: ((String) -> Unit)? = null,
    val onRemoveAttachment: (Int) -> Unit = {},
    val onModelClick: () -> Unit = {},
    /** 思考档位点选：写回当前模型（模型页「思考字段」与这里同一份配置）。 */
    val onThinkingLevelSelect: (Int) -> Unit = {},
    /** 自动压缩·摘要目标与保留比例（助手级参数，弹窗两个必填输入框即时写库；见 ConfigSection）。 */
    val onCompressParamsChange: (ratio: Int, keepPercent: Int) -> Unit = { _, _ -> },
    /** 压缩模型候选。 */
    val compressModels: List<com.mine.minechat.core.model.ModelInfo> = emptyList(),
    /** 压缩模型直切（空串 = 解绑，回落聊天模型；分流写见宿主）。 */
    val onCompressModelChange: (String) -> Unit = {},
    /** 采样（温度 / Top-p）：会话私有配置，null = 关闭 = 该键不进请求体。 */
    val onSamplingChange: (temperature: Float?, topP: Float?) -> Unit = { _, _ -> },
    /** 自动压缩·「立即压缩」：压当前显示会话，Skip / 失败均有 Snackbar 回音（见 [ChatCompressor]）。 */
    val onCompressNow: () -> Unit = {},
    val onBindingClick: () -> Unit = {},
    /**
     * 配置弹窗「工具」详情页的内容（0 = 本地工具 / 1 = MCP）。
     * 工具内容住 `feature:tools`，本模块不依赖它 ⇒ 由 **app 薄壳注入**。
     */
    val sessionToolsContent: @Composable (Int, SessionConfig?) -> Unit = { _, _ -> },
    /** 会话记忆页内容（app 薄壳注入：记忆内容住 feature:memory）。 */
    val sessionMemoryPage: @Composable (onBack: () -> Unit, onOpenFile: (String, String, com.mine.minechat.core.model.MemoryCategory) -> Unit) -> Unit = { _, _ -> },
    /** 记忆文件编辑页内容（app 薄壳注入；参数 = 文件名 / 类别 / 会话 id / 返回）。 */
    val sessionMemoryEditPage: @Composable (String, com.mine.minechat.core.model.MemoryCategory, String, () -> Unit) -> Unit = { _, _, _, _ -> },
    /** 点子代理行 → 进子代理会话页（app 壳接线导航；红线：feature 不认识路由） */
    val onOpenSubagent: (String) -> Unit = {},
)
package com.mine.minechat.feature.chat.composer

import androidx.compose.runtime.Composable
import com.mine.minechat.core.model.ChatMessagePart
import com.mine.minechat.core.model.SessionConfig
import com.mine.minechat.core.model.ThinkingConfig
import com.mine.minechat.feature.chat.voice.VoiceInputState
import dev.chrisbanes.haze.HazeState
import kotlinx.coroutines.flow.StateFlow

// ComposerBar 及其附件弹窗配置区的回调/配置一次性捆绑包，供 ChatScreen 层装配、ComposerBar 消费；
// 只装「接线」，会话状态（draft/attachments/generating 等）不入包。
data class ComposerBindings(
    val modelName: String = "",
    val hazeState: HazeState? = null,
    // 毛玻璃效果（全局一闸，与消息侧玻璃同开关）
    val glassBlur: Boolean = false,
    val messageAnimation: Boolean = false,
    // 当前模型级思考配置（模型页拥有；聊天面板只读展示）。
    val thinking: ThinkingConfig = ThinkingConfig(),
    // 输入栏胶囊外沿上下文环的数据（最后一轮真实 usage + 生效窗口）；null = 不画环，生成中让位给四色生成描边。
    val contextRing: ContextRingData? = null,
    // 点发送键：空闲 = 发送；生成中 = 入队（判据在 ComposerBar：无内容时同一个键是停止）。
    val onSendClick: () -> Unit = {},
    val onCancelGenerate: () -> Unit = {},
    val onPillDoubleClick: () -> Unit = {},
    val onPillLongClick: () -> Unit = {},
    // 长按后抬手（语音输入：松手即停止录音），与 onPillLongClick 成对。
    val onPillLongPressEnd: () -> Unit = {},
    // 语音输入状态与实时响度（0..1）；null = 该页不启用语音，录音期间以 pillAmplitude 画波形。
    val voiceState: StateFlow<VoiceInputState>? = null,
    val pillAmplitude: StateFlow<Float>? = null,
    val onDraftChange: (String) -> Unit = {},
    val onAddAttachments: (List<ChatMessagePart>) -> Unit = {},
    // 超长粘贴（单次插入超阈值）→ 宿主持落盘成文件附件；null = 不转换（只读页等）。
    val onLargePaste: ((String) -> Unit)? = null,
    val onRemoveAttachment: (Int) -> Unit = {},
    val onModelClick: () -> Unit = {},
    // 思考档位点选：写回当前模型（模型页「思考字段」与这里同一份配置）。
    val onThinkingLevelSelect: (Int) -> Unit = {},
    // 自动压缩·摘要目标与保留比例（助手级参数，弹窗两个必填输入框即时写库）。
    val onCompressParamsChange: (ratio: Int, keepPercent: Int) -> Unit = { _, _ -> },
    // 压缩模型候选。
    val compressModels: List<com.mine.minechat.core.model.ModelInfo> = emptyList(),
    // 压缩模型直切（空串 = 解绑，回落聊天模型）。
    val onCompressModelChange: (String) -> Unit = {},
    // 采样（温度 / Top-p）：会话私有配置，null = 关闭 = 该键不进请求体。
    val onSamplingChange: (temperature: Float?, topP: Float?) -> Unit = { _, _ -> },
    // 自动压缩·「立即压缩」：压当前显示会话，Skip / 失败均有 Snackbar 回音。
    val onCompressNow: () -> Unit = {},
    val onBindingClick: () -> Unit = {},
    // 配置弹窗「工具」详情页的内容（0 = 本地工具 / 1 = MCP），由 app 薄壳注入。
    val sessionToolsContent: @Composable (Int, SessionConfig?) -> Unit = { _, _ -> },
    // 会话记忆页内容（app 薄壳注入）。
    val sessionMemoryPage: @Composable (onBack: () -> Unit, onOpenFile: (String, String, com.mine.minechat.core.model.MemoryCategory) -> Unit) -> Unit = { _, _ -> },
    // 记忆文件编辑页内容（app 薄壳注入；参数 = 文件名 / 类别 / 会话 id / 返回）。
    val sessionMemoryEditPage: @Composable (String, com.mine.minechat.core.model.MemoryCategory, String, () -> Unit) -> Unit = { _, _, _, _ -> },
    // 点子代理行 → 进子代理会话页（app 壳接线导航；feature 不认识路由）
    val onOpenSubagent: (String) -> Unit = {},
)
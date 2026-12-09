package com.mine.mio.feature.chat.composer

import androidx.compose.runtime.Composable
import androidx.compose.runtime.staticCompositionLocalOf
import com.mine.mio.core.domain.command.SlashCommand
import com.mine.mio.core.model.Assistant
import com.mine.mio.core.model.ChatMessagePart
import com.mine.mio.core.model.ModelInfo
import com.mine.mio.core.model.SessionConfig
import com.mine.mio.core.model.SurfaceStyleMode
import com.mine.mio.core.model.ThinkingConfig
import com.mine.mio.feature.chat.navigation.SessionConfigTarget
import dev.chrisbanes.haze.HazeState
import kotlinx.coroutines.flow.StateFlow

// ComposerBar 的回调/配置一次性捆绑包，供 ChatScreen 层装配、ComposerBar 消费；
// 只装「接线」，会话状态（draft/attachments/generating 等）不入包。
data class ComposerBindings(
    val modelName: String = "",
    val permissions: PermissionControls? = null,
    val hazeState: HazeState? = null,
    // 全局表面材质模式（纯色 / 质感 / 玻璃）
    val surfaceStyleMode: SurfaceStyleMode = SurfaceStyleMode.Texture,
    val messageAnimation: Boolean = false,
    // 当前模型级思考配置（模型页拥有；聊天面板只读展示 + 快捷切档）。
    val thinking: ThinkingConfig = ThinkingConfig(),
    // 输入栏胶囊外沿上下文环的数据（最后一轮真实 usage + 生效窗口）；null = 不画环，生成中让位给四色生成描边。
    val contextRing: ContextRingData? = null,
    // 点发送键：空闲 = 发送；生成中 = 入队（判据在 ComposerBar：无内容时同一个键是停止）。
    val onSendClick: () -> Unit = {},
    val onCancelGenerate: () -> Unit = {},
    val onCompressNow: () -> Unit = {},
    val onPillDoubleClick: () -> Unit = {},
    val onPillLongClick: () -> Unit = {},
    // 长按后抬手（语音输入：松手即停止录音），与 onPillLongClick 成对。
    val onPillLongPressEnd: () -> Unit = {},
    // 语音输入状态与实时响度（0..1）；null = 该页不启用语音，录音期间以 pillAmplitude 画波形。
    val voiceState: StateFlow<com.mine.mio.core.audio.VoiceInputState>? = null,
    val pillAmplitude: StateFlow<Float>? = null,
    val onDraftChange: (String) -> Unit = {},
    val onAddAttachments: (List<ChatMessagePart>) -> Unit = {},
    // 超长粘贴（单次插入超阈值）→ 宿主持落盘成文件附件；null = 不转换（只读页等）。
    val onLargePaste: ((String) -> Unit)? = null,
    val onRemoveAttachment: (Int) -> Unit = {},
    // 当前显示会话 id（空 = 新聊天未落库态）；记忆整页路由的参数源。
    val sessionId: String = "",
    // 角色卡可选挂载（配置盒一键挂载/切换/卸载；空 = 通用对话）。
    val assistants: List<Assistant> = emptyList(),
    val currentAssistant: Assistant? = null,
    val onMountAssistant: (String?) -> Unit = {},
    // 模型 chip：候选（CHAT 类型）+ 当前选中 + 选中写回。
    val chatModels: List<ModelInfo> = emptyList(),
    val currentModelId: String = "",
    val onModelSelect: (String) -> Unit = {},
    // 思考档位点选：写回当前模型（模型页「思考字段」与这里同一份配置）。
    val onThinkingLevelSelect: (Int) -> Unit = {},
    // 配置盒整页路由：工具/绑定(注入)/压缩；第二参 = 点击瞬间的生效快照（配置子页首帧兜底）。
    val onOpenSessionConfig: (SessionConfigTarget, SessionConfig?) -> Unit = { _, _ -> },
    // 会话记忆整页路由（参数 = 会话 id）。
    val onOpenSessionMemory: (String) -> Unit = {},
    val onOpenSessionAutomation: ((String) -> Unit)? = null,
    // 斜杠命令悬浮面板候选与显式点击触发回调（仅点击触发，直发纯文本不拦截）。
    val slashCommands: List<SlashCommand> = emptyList(),
    val onSlashCommandClick: (SlashCommand, String) -> Unit = { _, _ -> },
)

// 输入区悬浮卡（待发送/任务清单）的采样源：ChatScaffoldContent 注入，卡读它走输入框同槽表面体系
data class ComposerGlass(val hazeState: HazeState? = null)

val LocalComposerGlass = staticCompositionLocalOf { ComposerGlass() }

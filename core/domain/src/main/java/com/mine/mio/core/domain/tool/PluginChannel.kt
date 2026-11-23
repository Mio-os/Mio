package com.mine.mio.core.domain.tool

import kotlinx.coroutines.flow.StateFlow
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

// 外部通道消息场景类型：私聊 / 群聊 / 群话题（同一套入站协议，按字段区分行为）。
@Serializable
enum class ChannelChatType {
    @SerialName("dm")
    DM,

    @SerialName("group")
    GROUP,

    @SerialName("topic")
    TOPIC,
}

// 外部会话隔离粒度：决定宿主路由器如何计算 SessionKey。
@Serializable
enum class ChannelScope {
    @SerialName("per_chat")
    PER_CHAT,

    @SerialName("per_thread")
    PER_THREAD,

    @SerialName("per_user")
    PER_USER,

    @SerialName("shared")
    SHARED,
}

// 群聊触发策略：mention = 仅 @/回复/关键词触发（其余进入旁路缓冲）；always = 每条都触发。
@Serializable
enum class ChannelGroupTrigger {
    @SerialName("mention")
    MENTION,

    @SerialName("always")
    ALWAYS,
}

// 公共入站信封：通道插件通过 mio.channel.emit(...) 交给宿主的标准化外部消息。
@Serializable
data class ChannelInboundMessage(
    val chatType: ChannelChatType = ChannelChatType.DM,
    val chatId: String,
    val threadId: String? = null,
    val messageId: String? = null,
    val senderId: String = "",
    val senderName: String = "",
    val text: String = "",
    val images: List<String> = emptyList(),
    val mentioned: Boolean = false,
    val replyToBot: Boolean = false,
)

// 公共出站信封：宿主在对应会话回复完成后回调插件 send 函数发回外部平台。
@Serializable
data class ChannelOutboundMessage(
    val chatId: String,
    val threadId: String? = null,
    val replyToMessageId: String? = null,
    val text: String = "",
    val images: List<String> = emptyList(),
)

// 插件配置的路由目标（来自 manifest.settings 的 session / assistant 类型字段）。
sealed interface ChannelTargetBinding {
    data class Session(val sessionId: String) : ChannelTargetBinding
    data class Assistant(val assistantId: String) : ChannelTargetBinding
}

// 宿主通道宿主消费的插件描述符（不包含脚本源码等私有实现细节）。
data class ChannelPluginDescriptor(
    val pluginId: String,
    val pluginName: String,
    val enabled: Boolean,
    val pollIntervalMs: Long,
    val defaultScope: ChannelScope,
    val defaultGroupTrigger: ChannelGroupTrigger,
    val historyLimit: Int,
    val keywords: List<String>,
    val missingRequiredSettings: List<String>,
    val targetBinding: ChannelTargetBinding?,
    val configRevision: Long,
)

// 公共通道会话定位引用（用于 resetSession / stop 等通道控制操作）。
@Serializable
data class ChannelSessionRef(
    val chatType: ChannelChatType = ChannelChatType.DM,
    val chatId: String,
    val threadId: String? = null,
    val senderId: String = "",
)

// 插件执行适配器（core:plugin 实现，core:runtime 消费——保持模块单向依赖）。
interface PluginChannelAdapter {
    val descriptors: StateFlow<List<ChannelPluginDescriptor>>
    suspend fun poll(
        pluginId: String,
        onEmit: (ChannelInboundMessage) -> Unit,
        onResetSession: (ChannelSessionRef) -> Boolean = { false },
        onStop: (ChannelSessionRef) -> Boolean = { false },
    )
    suspend fun send(pluginId: String, outbound: ChannelOutboundMessage)
}

// 单个插件通道的实时运行状态（供详情页只读展示）。
data class ChannelStatus(
    val pluginId: String,
    val state: State,
    val detail: String = "",
    val activeRoutes: Int = 0,
    val lastActivityAt: Long = 0L,
) {
    enum class State { IDLE, RUNNING, MISSING_CONFIG, ERROR }
}

interface ChannelStatusProvider {
    val statuses: StateFlow<Map<String, ChannelStatus>>
}

// 后台保活前台服务实时态（供详情页直接观测，绝不静默吞错）。
data class DaemonState(
    val running: Boolean = false,
    val lastError: String? = null,
)

// Android 后台保活控制口（app/infra 实现，feature:tools 只通过本接口展示状态与跳转系统权限页）。
interface KeepAliveControl {
    val daemonState: StateFlow<DaemonState>
    fun isBatteryOptimizationIgnored(): Boolean
    fun requestIgnoreBatteryOptimization()
    fun isNotificationAllowed(): Boolean
    fun openNotificationSettings()
    fun openAutoStartSettings()
    fun isDaemonRunning(): Boolean = daemonState.value.running
    fun syncDaemonState()
}

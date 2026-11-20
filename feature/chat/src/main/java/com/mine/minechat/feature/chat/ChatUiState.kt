package com.mine.minechat.feature.chat

import com.mine.minechat.core.domain.session.AgentRetry
import com.mine.minechat.core.model.ChatMessage
import com.mine.minechat.core.model.ChatMessagePart

// 聊天页 UI 状态：消息列表 + 生成中标记 + 草稿 + 附件 + 顶部标题栏。
data class ChatUiState(
    // 消息列表（角色 + 多段内容块，含树字段）
    val messages: List<ChatMessage> = emptyList(),
    // 每个消息 id → 其同轮全部版本 id（左右切换用；单版本只有自身）
    val versions: Map<String, List<String>> = emptyMap(),
    // 更早的页还没驻留（分页）：= 窗口没铺到链首 ⇒ 顶部预取该继续往上翻。短会话恒 false（不分页）
    val hasOlder: Boolean = false,
    // 正在拼接更早一页（读回全链期间）：顶部浮条显隐判据（见 LoadOlderChip）
    val loadingOlder: Boolean = false,
    val newerCount: Int = 0,
    val loadingNewer: Boolean = false,
    // 是否正在等待助手响应（决定是否显示生成中动效）
    val generating: Boolean = false,
    internal val liveReplyId: String? = null,
    internal val activeRunId: String? = null,
    // 是否仍在等待首个响应字符（点发送 → 收到第一个 delta 前）：决定胶囊描边「闪烁」与列表转圈，收到首字符后转 false
    val awaitingFirstToken: Boolean = false,
    // 轮间等待（工具循环：工具结果回填完 → 下一轮首 delta 前）：列表底部转圈重新亮起；与上者分立（滚动意图③只认上者的上升沿）
    val awaitingRound: Boolean = false,
    // 流程 Run 当前节点名（null = 非流程/未在飞）——列表底部转圈旁显示「节点 · 名称」
    val flowNode: String? = null,
    // 瞬态重试态（null = 不在重试；内核 KernelLive.retry 直投）：转圈旁显「重试 n/m · 原因」
    val retrying: AgentRetry? = null,
    // 输入框草稿文本
    val draft: String = "",
    // 待发送附件（图片 / 文件，按添加顺序；发送时与草稿文本合一进用户消息 parts）
    val attachments: List<ChatMessagePart> = emptyList(),
    // 顶部标题栏：会话标题（空白 → 由 UI 回退显示默认「新聊天」；普通形态顶栏只显示这一行）
    val sessionTitle: String = "",
    // 当前会话 id（null = 未选中会话；作为会话维度滚动/草稿记忆的 key）
    val sessionId: String? = null,
    // 本会话时间线装载中（切壳无缓存占位时置 true，内容就绪/乐观收养即 false）：消息区骨架屏判据
    val sessionLoading: Boolean = false,
    // 冷启动恢复的主会话槽：内容就绪时直接替换骨架。
    val coldSessionRestore: Boolean = false,
)

package com.mine.mio.feature.chat

import com.mine.mio.core.domain.session.AgentRetry
import com.mine.mio.core.model.ChatMessage
import com.mine.mio.core.model.ChatMessagePart

// 聊天页 UI 状态：消息列表 + 生成中标记 + 草稿 + 附件 + 顶部标题栏。
data class ChatUiState(
    // 消息列表（角色 + 多段内容块，含树字段）
    val messages: List<ChatMessage> = emptyList(),
    // 单轨语义：仅首条用户消息前的开场白可含多版本 id（供 < 1/N > 左右切换），发消息后全收口单元素
    val versions: Map<String, List<String>> = emptyMap(),
    // 更早的页还没驻留（分页）：= 窗口没铺到链首 ⇒ 顶部预取该继续往上翻。短会话恒 false（不分页）
    val hasOlder: Boolean = false,
    // 正在拼接更早一页（读回全链期间）：顶部浮条显隐判据（见 LoadOlderChip）
    val loadingOlder: Boolean = false,
    val newerCount: Int = 0,
    // 是否正在等待助手响应（决定是否显示生成中动效）
    val generating: Boolean = false,
    internal val liveReplyId: String? = null,
    internal val activeRunId: String? = null,
    // 主动发送的用户行 ID。列表等该行进入尾部窗口再处理回底。
    internal val sentMessageId: String? = null,
    // 本轮模型网络请求在途且尚未收到首个响应：驱动列表加载指示器与底部胶囊呼吸效果，收到首响应后转 false（胶囊转旋转）
    val awaitingFirstToken: Boolean = false,
    // 流程 Run 当前节点名（null = 非流程/未在飞）——列表底部转圈旁显示「节点 · 名称」
    val flowNode: String? = null,
    // 生命周期活动阶段文案（如插件钩子或回合自动化活动）；非空时驱动加载指示器与阶段标签
    val activityLabel: String? = null,
    // 瞬态重试态（null = 不在重试；内核 KernelLive.retry 直投）：转圈旁显「重试 n/m · 原因」
    val retrying: AgentRetry? = null,
    // 输入框草稿文本
    val draft: String = "",
    // 待发送附件（图片 / 文件，按添加顺序；发送时与草稿文本合一进用户消息 parts）
    val attachments: List<ChatMessagePart> = emptyList(),
    // 当前会话 id（null = 未选中会话；作为会话维度滚动/草稿记忆的 key）
    val sessionId: String? = null,
    // 本会话时间线装载中（切壳无缓存占位时置 true，内容就绪/乐观收养即 false）：消息区骨架屏判据
    val sessionLoading: Boolean = false,
    // 冷启动恢复的主会话槽：内容就绪时直接替换骨架。
    val coldSessionRestore: Boolean = false,
)

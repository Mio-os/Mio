package com.mine.minechat.core.model

/**
 * 消息角色：用户 / 助手（系统提示词属助手配置，不是可见消息，不进角色枚举）。
 *
 * ⚠ **枚举名是落库契约，不得改名**：`message.role` 列存的就是 [name]（写侧 `MessageRepositoryImpl`），
 * 读侧（主页统计的 `role = :userRole` 过滤）用同一表达式 ⇒ 改名会让**存量行静默失配**（统计归零、不报错）。
 * 该约束由 `ChatRoleContractTest` 焊死（2026-09-26 性能债务 #15）。
 */
enum class ChatRole { User, Assistant }

/**
 * 一条消息：角色 + 有序内容块列表。
 * 接消息树后承载树字段（对齐方案 §3.5`message` 表）：[parentId]（回复谁）、
 * [swipeGroupId]/[versionIndex]/[isSelected]（同轮多版本 / 左右切换）。渲染与 history 只用前三个字段，树字段默认空不破坏现有调用。
 */
data class ChatMessage(
    val id: String,
    val role: ChatRole,
    val parts: List<ChatMessagePart>,
    val parentId: String? = null,
    val swipeGroupId: String? = null,
    val versionIndex: Int = 0,
    val isSelected: Boolean = true,
    val modelId: String? = null,
    val createdAt: Long = 0L,
    val finishedAt: Long? = null,
    // 本次生成的 token 累计（多轮工具循环求和，2026-10-17 语义升级——旧「末轮快照」退役）+ 任务级统计
    val usage: TokenUsage? = null,
    /**
     * **最后一轮**请求的真实 usage（2026-10-22 上下文环）：多轮工具循环时取末轮，与 [usage] 的
     * 「本次生成累计」分立——下一轮发送的上下文 ≈ 本值输入 + 本值输出。无回报（老库/网关不给 usage）为 null。
     */
    val lastUsage: TokenUsage? = null,
    val stats: GenerationStats? = null,
)
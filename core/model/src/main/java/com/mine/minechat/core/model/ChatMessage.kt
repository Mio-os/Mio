package com.mine.minechat.core.model

/**
 * 消息角色：用户 / 助手（系统提示词属助手配置，不是可见消息，不进角色枚举）。
 *
 * ⚠ **枚举名是落库契约，不得改名**：`message.role` 列存的就是 [name]（写侧 `MessageRepositoryImpl`），
 * 读侧（主页统计的 `role = :userRole` 过滤）用同一表达式 ⇒ 改名会让**存量行静默失配**（统计归零、不报错）。
 * 该约束由 `ChatRoleContractTest` 焊死。
 */
enum class ChatRole { User, Assistant }

/**
 * 消息来源 kind（2026-11-04 DSH `MessageSource` 对齐）：「谁叫醒的这轮」随消息落库，
 * 与 role 正交——role 管**协议语义**（user/assistant），source 管**人类视图**（用户气泡 vs 触发卡）。
 *
 * ⚠ **字面量是落库契约**：`message.source` 列存这些小写串（取值 = 内核 `RunSource.name.lowercase()`），
 * 不进 prompt（正文自述框定由生产者写，同 DSH「不按来源自动加包装」）。
 * 该约束由 `MessageSourceContractTest` 焊死。
 */
object MessageSource {
    /** 用户亲手输入（UI 发送 / 子代理任务首发——对齐 DSH manager.js 的 `kind:'user'`）。 */
    const val USER = "user"
    /** 定时唤醒。 */
    const val SCHEDULE = "schedule"
    /** goal 续跑轮。 */
    const val GOAL = "goal"
    /** 子代理终局回报（喂回父会话）。 */
    const val SUBAGENT = "subagent"
    /** 后台作业完成回报。 */
    const val JOB = "job"
    /** 外部调用（AppFunctions / 调试接收器）。 */
    const val EXTERNAL = "external"
}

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
    /** 消息来源（[MessageSource]；默认/旧行回落 = 用户输入——历史行语义不变）。 */
    val source: String = MessageSource.USER,
    val createdAt: Long = 0L,
    val finishedAt: Long? = null,
    // 本次生成的 token 累计+ 任务级统计
    val usage: TokenUsage? = null,
    /**
     * **最后一轮**请求的真实 usage：多轮工具循环时取末轮，与 [usage] 的
     * 「本次生成累计」分立——下一轮发送的上下文 ≈ 本值输入 + 本值输出。无回报（老库/网关不给 usage）为 null。
     */
    val lastUsage: TokenUsage? = null,
    val stats: GenerationStats? = null,
)
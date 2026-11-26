package com.mine.mio.core.model

// 消息角色：用户 / 助手；⚠ 枚举名是 message.role 列的落库契约，不得改名（ChatRoleContractTest 焊死）
enum class ChatRole { User, Assistant }

// 子代理回执在哪个主 run 边界落入聊天记录。枚举名随回执行持久化。
enum class ReceiptPlacement { SAME_RUN, NEW_RUN }

// 消息来源 kind：「谁叫醒的这轮」，与 role 正交；⚠ 小写字面量是 message.source 列的落库契约（MessageSourceContractTest 焊死）
object MessageSource {
    // 用户亲手输入（UI 发送 / 子代理任务首发）
    const val USER = "user"
    // 定时唤醒
    const val SCHEDULE = "schedule"
    // goal 续跑轮
    const val GOAL = "goal"
    // 子代理终局回报（喂回父会话）
    const val SUBAGENT = "subagent"
    // 后台作业完成回报
    const val JOB = "job"
    // 外部调用（AppFunctions / 调试接收器）
    const val EXTERNAL = "external"
    // 记忆沉淀轮（MEMORY 子会话里被派发的主聊天生成）
    const val MEMORY = "memory"
}

// 一条消息：角色 + 有序内容块列表 + 消息树字段（parentId/swipeGroupId/versionIndex/isSelected，同轮多版本左右切换）
data class ChatMessage(
    val id: String,
    val role: ChatRole,
    val parts: List<ChatMessagePart>,
    val parentId: String? = null,
    val swipeGroupId: String? = null,
    val versionIndex: Int = 0,
    val isSelected: Boolean = true,
    val modelId: String? = null,
    // 消息来源（默认/旧行回落 = 用户输入）
    val source: String = MessageSource.USER,
    val createdAt: Long = 0L,
    val finishedAt: Long? = null,
    // 本次生成的 token 累计 + 任务级统计
    val usage: TokenUsage? = null,
    // 最后一轮请求的真实 usage（与 usage 的「本次生成累计」分立）；无回报为 null
    val lastUsage: TokenUsage? = null,
    val stats: GenerationStats? = null,
    // 仅在交付边界明确时填写；历史回执和随用户恢复发送的回执为空。
    val receiptPlacement: ReceiptPlacement? = null,
    // 所属内核运行身份：同一 Run 下的触发锚、轮内插话/同轮回执与助手回复共享同一 runId；普通用户手发消息为 null。
    val runId: String? = null,
)

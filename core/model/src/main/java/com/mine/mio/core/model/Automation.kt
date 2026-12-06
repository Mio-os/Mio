package com.mine.mio.core.model

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

@Serializable
enum class AutomationKind { SYSTEM, USER }

@Serializable
enum class ExecutionKind { SESSION_WAKE, CHILD, INJECT }

sealed class AutomationTarget(val anchorType: String, val anchorId: String) {
    data object All : AutomationTarget("GLOBAL", "")
    data class Assistant(val id: String) : AutomationTarget("ASSISTANT", id)
    data class Session(val id: String, val assistantId: String) : AutomationTarget("SESSION", id)
}

@Serializable
enum class AutomationPosition { BEFORE_REPLY, AFTER_REPLY }

@Serializable
enum class AutomationAction {
    PROMPT, STORY_SCENE;

    val usesSchedule: Boolean get() = this == PROMPT
}

const val STORY_PRESET_ID = "builtin_story_writing"

// 触发器（密封族，六种；任务持集合，OR 语义——任一到期/命中即触发）：
// 时间五族（At/After/Every/Daily/Weekly/Cron——编辑器里 At/After 合并「一次性」档）
// + 轮次 Rounds（每 N 轮）。Event 触发器族已退役（2026-11-09 v2）——
// turn_finished 不再是用户可选的触发方式，降级为引擎内部轮次计数信号（喂 Rounds 的评估）。
@Serializable
sealed class AutomationTrigger {

    // 绝对时刻（一次性，严格未来）
    @Serializable
    @SerialName("at")
    data class At(val instant: Long) : AutomationTrigger()

    // 相对延迟（一次性，宿主真实时钟锚定；秒口径对齐 schedule_create 的 after_seconds）
    @Serializable
    @SerialName("after")
    data class After(val delaySeconds: Long) : AutomationTrigger()

    // 固定间隔（≥60s，锚定保存时刻）
    @Serializable
    @SerialName("every")
    data class Every(val intervalSeconds: Long) : AutomationTrigger()

    // 每日墙钟（IANA 时区，缺时刻跳过）
    @Serializable
    @SerialName("daily")
    data class Daily(val time: String, val zone: String) : AutomationTrigger()

    // 每周墙钟（ISO 星期集合 1-7）
    @Serializable
    @SerialName("weekly")
    data class Weekly(val time: String, val zone: String, val weekdays: Set<Int>) : AutomationTrigger()

    // 五段 Vixie cron（显式时区，规范化存储）
    @Serializable
    @SerialName("cron")
    data class Cron(val expression: String, val zone: String) : AutomationTrigger()

    // 来源会话每完成 N 个用户轮次触发一次。
    @Serializable
    @SerialName("rounds")
    data class Rounds(val everyNTurns: Int) : AutomationTrigger()
}

// 一个自动化任务（静态定义）
// 目标范围决定默认配置层，执行类型和触发条件决定调度。
@Serializable
data class AutomationTask(
    val id: String,
    val title: String,
    val kind: AutomationKind = AutomationKind.USER,
    val enabled: Boolean = true,
    // 触发器集合（多选 OR；至少一个才可能触发）
    val triggers: List<AutomationTrigger> = emptyList(),
    // 范围（锚）：决定投递或派生的目标
    // ASSISTANT = 指定助手下的会话 | GLOBAL = 全部会话
    // SESSION = 绑定既有会话（会话入口新建时固定）
    val anchorType: String,  // "SESSION" | "ASSISTANT" | "GLOBAL"
    val anchorId: String,   // 会话 id | 助手 id | ""
    val execution: ExecutionKind = ExecutionKind.CHILD,
    // 模型、预设及工具是生效配置的便捷投影，完整配置见 resolvedConfig。
    val modelId: String = "",
    val presetId: String = "",
    val toolGroups: List<String> = emptyList(),
    val recurring: Boolean = true,
    val maxRuns: Int? = null,
    val createdAt: Long = 0L,
    val updatedAt: Long = 0L,
    // 观测面
    val nextFireAt: Long? = null,
    val lastRunAt: Long? = null,
    val runCount: Int = 0,
    val consecutiveMisses: Int = 0,
    val action: AutomationAction = AutomationAction.PROMPT,
    val position: AutomationPosition = AutomationPosition.AFTER_REPLY,
    val returnResult: Boolean = execution == ExecutionKind.INJECT,
    val presetBindingRequired: Boolean = false,
    val bindingOverrides: AgentConfigOverrides = AgentConfigOverrides(),
    val resolvedConfig: AgentConfigBaseline? = null,
    val scopeAvailable: Boolean = true,
    val recipe: AutomationRecipe? = null,
    // 会话定时唤醒（SESSION_WAKE）的直接触发消息（作为用户消息送入会话，不绕过会话预设）；空串走旧标题回退。
    val prompt: String = "",
    // 一次性定时唤醒的提前取消条件：指定 job_id/agent_id 或 "*"（本会话任一后台终态事件）到达时自动撤销本定时任务。
    val cancelOnJobId: String? = null,
)

fun AutomationTask.hasTimeTrigger() = triggers.any { it !is AutomationTrigger.Rounds }

// 会话定时唤醒（SESSION_WAKE）仅填 prompt 且未显式覆写预设时，直接沿用当前会话的生效配置与预设。
fun AutomationTask.inheritsSessionWakeConfig(): Boolean =
    execution == ExecutionKind.SESSION_WAKE &&
        prompt.isNotBlank() &&
        SessionConfig::presetId.name !in bindingOverrides.fields &&
        (resolvedConfig != null || presetId.isBlank())

fun AutomationTask.isSupportedSetup() = recipe?.validFor(this) ?: when (execution) {
    ExecutionKind.INJECT -> !hasTimeTrigger()
    ExecutionKind.CHILD -> !returnResult || !hasTimeTrigger() || anchorType == "SESSION"
    ExecutionKind.SESSION_WAKE -> anchorType == "SESSION" && anchorId.isNotBlank() && hasTimeTrigger() && triggers.none { it is AutomationTrigger.Rounds }
}

fun AutomationTask.appliesTo(sessionId: String, assistantId: String): Boolean = when (anchorType) {
    "SESSION" -> anchorId == sessionId
    "ASSISTANT" -> anchorId == assistantId
    "GLOBAL" -> true
    else -> false
}

// ── 运行模型 ──

// 一次触发的完整执行状态
@Serializable
enum class AutomationRunStatus { RUNNING, COMPLETED, FAILED, SKIPPED }

// 一条宿主任务的运行记录
@Serializable
data class AutomationRun(
    val id: Long = 0,
    val taskId: String,
    // 子代理轨 = 子会话 id；主线程轨 = 投递目标会话 id
    val sessionId: String? = null,
    val startedAt: Long,
    val finishedAt: Long? = null,
    val status: AutomationRunStatus = AutomationRunStatus.RUNNING,
    val error: String? = null,
    val durationMs: Long = 0,
    val usagePromptTokens: Int? = null,
    val usageCompletionTokens: Int? = null,
    val kernelRunId: String? = null,
    val triggerKey: String? = null,
    val logicalTarget: String? = null,
    val sourceSessionId: String? = null,
    val sourceReplyId: String? = null,
    val ruleVersion: Long? = null,
    val inputIds: List<String> = emptyList(),
    val configSnapshot: String? = null,
)

// ── 事件总线 ──

// App 内事件（引擎内部信号面；发射点 = 框架状态变迁处）
// 2026-11-09 v2：SESSION_LEFT / CONTEXT_COMPACTED / APP_HIDDEN / APP_STARTED 四事件随记忆调度判据
// 迁出记忆整体退役——沉淀触发 = 任务上的 Rounds/时间触发器；turn_finished 只喂 Rounds 计数。
object AutomationEvent {
    // 一轮生成成功后（Rounds 触发器的唯一评估信号，带 sessionId 载荷）
    const val TURN_COMMITTED = "turn_committed"
    const val TURN_FINISHED = "turn_finished"
}

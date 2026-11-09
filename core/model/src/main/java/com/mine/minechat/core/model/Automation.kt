package com.mine.minechat.core.model

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

// ── 任务模型（2026-11-09 v2：触发多选 + 执行三型 + 范围 + 三件套）──

// 任务种类：内置系统任务（记忆沉淀等，身份锁：标题/类型不可改）| 用户任务
enum class AutomationKind { SYSTEM, USER }

// 执行类型：主线程 | 子代理
// DELIVER = 主线程：提示词投进锚会话当一轮对话（就当你发了一句话）；
// CHILD = 子代理：派子会话处理，不回主线（结果留在子会话，可回看可续话）；
// MEMORY = 子代理的记忆预制配方（SYSTEM 任务专用：窗口 fork + 沉淀预设 + memory 工具组）。
// 旧 ISOLATED 退役（2026-11-09 v2）；「子代理返回主线」留作将来 ReturnPolicy.TO_PARENT 的回归位。
enum class ExecutionKind { DELIVER, CHILD, MEMORY }

// 回传策略（v2 全 SILENT；TO_PARENT = 将来「子代理跑完结论投回父会话」的回归位）
enum class ReturnPolicy { TO_SESSION, NOTIFY, SILENT }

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

    // 每 N 轮：锚会话的待整理轮次 ≥ N 即触发（持久计数——进度标记在库，进程被杀不清零；
    // 沉淀完成后标记前移，计数自然清零）。轮 = 现有 pendingTurns 口径（时间线消息 ∖ 已沉淀标记）。
    @Serializable
    @SerialName("rounds")
    data class Rounds(val everyNTurns: Int) : AutomationTrigger()
}

// 一个自动化任务（静态定义）
// 四轴：执行类型 × 范围（锚）× 触发器集合 × 三件套（空 = 继承锚）
data class AutomationTask(
    val id: String,
    val title: String,
    val prompt: String,
    val kind: AutomationKind = AutomationKind.USER,
    val enabled: Boolean = true,
    // 触发器集合（多选 OR；至少一个才可能触发）
    val triggers: List<AutomationTrigger> = emptyList(),
    // 范围（锚）：决定投递/fork 的目标与三件套的继承源
    // SESSION = 指定会话 | ASSISTANT = 指定助手（主线程=每次单开新会话；子代理=该助手全部会话）| GLOBAL = 全部
    val anchorType: String,  // "SESSION" | "ASSISTANT" | "GLOBAL"
    val anchorId: String,    // 会话 id | 助手 id | ""
    val execution: ExecutionKind = ExecutionKind.CHILD,
    // 三件套（任务级配置覆盖；空 = 继承锚解析；主线程×指定会话沿用时不覆盖——进别人的会话用别人的配置）
    val modelId: String = "",
    val presetId: String = "",
    val toolGroups: List<String> = emptyList(),
    val returnPolicy: ReturnPolicy = ReturnPolicy.SILENT,
    val recurring: Boolean = true,
    val maxRuns: Int? = null,
    val createdAt: Long = 0L,
    val updatedAt: Long = 0L,
    // 观测面
    val nextFireAt: Long? = null,
    val lastRunAt: Long? = null,
    val runCount: Int = 0,
    val consecutiveMisses: Int = 0,
)

// ── 运行模型 ──

// 一次触发的完整执行状态
enum class AutomationRunStatus { RUNNING, COMPLETED, FAILED, SKIPPED }

// 一次运行（每次触发 = 一次 run；fan-out 逐目标各一条）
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
)

// ── 事件总线 ──

// App 内事件（引擎内部信号面；发射点 = 框架状态变迁处）
// 2026-11-09 v2：SESSION_LEFT / CONTEXT_COMPACTED / APP_HIDDEN / APP_STARTED 四事件随记忆调度判据
// 迁出记忆整体退役——沉淀触发 = 任务上的 Rounds/时间触发器；turn_finished 只喂 Rounds 计数。
object AutomationEvent {
    // 一轮生成成功后（Rounds 触发器的唯一评估信号，带 sessionId 载荷）
    const val TURN_FINISHED = "turn_finished"
    // 后台作业完成（常量保留未接线）
    const val JOB_FINISHED = "job_finished"
}

package com.mine.minechat.core.model

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

// ── 任务模型 ──

// 任务种类：内置系统任务（记忆沉淀等，不可编辑/删除）| 用户任务
enum class AutomationKind { SYSTEM, USER }

// 执行形态：投进锚会话当一轮对话 | 独立 AUTO 会话子代理
enum class ExecutionKind { DELIVER, ISOLATED }

// 回传策略（ISOLATED 专用；DELIVER 恒为 TO_SESSION）
enum class ReturnPolicy { TO_SESSION, NOTIFY, SILENT }

// 触发器（密封族）：时间（六选择器）| 事件（App 内状态变迁）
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

    // 事件触发（App 内事件名集合，OR 语义）
    @Serializable
    @SerialName("event")
    data class Event(val events: Set<String>) : AutomationTrigger()
}

// 一个自动化任务（静态定义）
data class AutomationTask(
    val id: String,
    val title: String,
    val prompt: String,
    val kind: AutomationKind = AutomationKind.USER,
    val enabled: Boolean = true,
    val trigger: AutomationTrigger,
    // 锚：决定模型/工具/配置；全局锚 = builtin_system
    val anchorType: String,  // "SESSION" | "ASSISTANT" | "GLOBAL"
    val anchorId: String,    // 会话 id | 助手 id | ""
    val execution: ExecutionKind = ExecutionKind.ISOLATED,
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

// 一次运行（每次触发 = 一次 run）
data class AutomationRun(
    val id: Long = 0,
    val taskId: String,
    // ISOLATED 轨 = AUTO 会话 id（转录载体）；DELIVER 轨 = 锚会话里的消息 id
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

// App 内事件（触发器订阅面；发射点 = 框架各处状态变迁处）
object AutomationEvent {
    // 一轮生成成功后
    const val TURN_FINISHED = "turn_finished"
    // 用户离开会话
    const val SESSION_LEFT = "session_left"
    // 上下文压缩成功后
    const val CONTEXT_COMPACTED = "context_compacted"
    // 应用切后台
    const val APP_HIDDEN = "app_hidden"
    // 应用启动
    const val APP_STARTED = "app_started"
    // 后台作业完成
    const val JOB_FINISHED = "job_finished"
}

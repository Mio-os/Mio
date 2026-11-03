package com.mine.minechat.core.kernel

/**
 * 内核公开类型（M1/P1·T1.2）。
 *
 * 设计口径见 `design/功能/Agent内核/方案.md` §7：
 * - [RunId] 是 `submit` 的唯一返回值语义（**不是 Future/句柄**），P2 落盘时原样复用；
 * - [RunSource] 让「谁叫醒的」成为一等事实（UI / 定时 / 作业 / 子代理 / 外部）；
 * - [SessionView] 是 UI 唯一的读口（conflate 后的状态，不是事件流）。
 */

/** 一次运行的稳定标识（UUID 字符串；P2 落盘后跨进程仍然有效）。 */
@JvmInline
value class RunId(val value: String)

/** 唤醒源：同一条 run 链路上「谁让它跑的」。 */
enum class RunSource { USER, SCHEDULE, JOB, SUBAGENT, EXTERNAL, GOAL }

/** 会话级状态（内核视角；`QUEUED` = 有活但前面还有一轮在跑）。 */
enum class SessionState { IDLE, RUNNING, QUEUED }

/** 运行级状态（`INTERRUPTED` = 进程死时未收尾，启动对账补记；P2）。 */
enum class RunState { RUNNING, COMPLETED, FAILED, CANCELLED, QUEUED, INTERRUPTED }

/** UI 读口：某会话此刻的状态快照（同一会话串行 ⇒ 最多一个在飞）。 */
data class SessionView(
    val sessionId: String,
    val state: SessionState = SessionState.IDLE,
    val activeRunId: RunId? = null,
    val queued: Int = 0,
    /** T1.5：在飞回合号（0 = 无在飞）；来源 = [com.mine.minechat.core.agent.AgentLoopListener]。 */
    val activeTurn: Int = 0,
    /** T1.5：在飞步号（0 = 尚未进入第一步）。 */
    val activeStep: Int = 0,
    /** 在飞 run 的唤醒源（IDLE 时为 null）。 */
    val activeSource: RunSource? = null,
    /**
     * P2：该会话上一轮是否**进程中断**（启动对账补记）。新一轮 submit 即清除。
     * UI 用它决定是否显示「上一轮已中断」；不出现"幽灵生成中"。
     */
    val interrupted: Boolean = false,
)

/** 单次运行的记录（进程内；P2 落盘）。 */
data class RunRecord(
    val runId: RunId,
    val sessionId: String,
    val source: RunSource,
    val state: RunState,
    val startedAt: Long,
    /** 最近一次上报的回合/步（T1.5；结束保留，供排障与 P2 恢复）。 */
    val turn: Int = 0,
    val step: Int = 0,
    /** 终局产物：助手消息的 DB id（内存 only 不落盘；外部调用方据此查 DB 取内容）。null = 未收口。 */
    val resultMessageId: String? = null,
)

/**
 * #64 P6：会话在飞态的**内核单一真相**（run 级轮相位）——UI 只派生不写。
 *
 * 生命周期：`startLocked` 建（带 [TurnRequest.replyId]）→ RunProgress 按事实翻转旗标 →
 * `finish`/`forget` 清（同会话串行 ⇒ 每会话至多一条）。
 * 刻意**不含** parts 内容（那是投影层的事件累积，见 #10 合并窗口）与气泡身份
 * （replacedId/swipeGroupId 属表现层注册表）——内核只管「跑到哪个相位」。
 */
data class KernelLive(
    val runId: RunId,
    /** UI 气泡锚（请求带来；null = 无 UI 锚的程序化轮）。 */
    val replyId: String? = null,
    /** 仍在等本轮首个内容 delta（每轮首 delta 熄灭，同时熄轮间等待）。 */
    val awaitingFirstToken: Boolean = true,
    /** 工具批已回填、下一轮请求在途（下一轮首 delta 熄灭）。 */
    val awaitingRound: Boolean = false,
    /** #65：流程 Run 当前节点名（NodeStarted 写入；run 终局随本对象一起清）。 */
    val flowNode: String? = null,
)
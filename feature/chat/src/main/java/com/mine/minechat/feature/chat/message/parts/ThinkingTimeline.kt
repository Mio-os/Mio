package com.mine.minechat.feature.chat.message.parts

import com.mine.minechat.core.model.log.MineLog
import java.util.Locale

/**
 * 思考容器观感取证 —— **轻标记（只记时间戳，不测几何）**。TODO(debug) 结案后整体移除。
 *
 * ## 为什么是"轻标记"而不是几何探针
 * 待回答的问题只有一个：**正文出现时是「一个 chunk 满高弹出」还是「逐 chunk 长上来」？**
 * 这个区别**几个时间戳就能分开**，不需要量几何。
 *
 * ## 工作流（必须遵守）
 * **用户复现 → 抓日志**。故每次 [send]（点发送/继续）都**重新开一轮**
 * （清空上一轮标记）⇒ 日志尾部那一段永远对应**最后一次操作**，不必人工找。
 * 所有时间戳都附**相对 [send] 的毫秒差**，与录屏首帧直接对齐。
 *
 * ## 与 [ThinkingProbe] 的分工（勿混用）
 * - **[ThinkingProbe]** = **几何取证**（top/bot/Δh/Δtop），低频（点击 / +200ms / +700ms）
 * - **本类** = **时序取证**（谁在哪一帧发生），零几何、单行输出
 *
 * 高频打点的代价控制：日志 sink 是**同步文件 IO**（T17 教训：热路径逐次打印会自造卡顿并污染测量）。
 * 故**每个标记点每轮只打一次**（重复触发静默）——思考流式几百个 delta 也只留首行。
 */
internal object ThinkingTimeline {
    private const val TAG = "ThinkTime"

    // 限流键（= 事件类型，**不含载荷**；详见 mark() 里的事故记录）
    private const val KIND_SEND = "K1"
    private const val KIND_THINKING = "K2"
    private const val KIND_COLLAPSED = "K3"
    private const val KIND_ANSWER = "K4"
    private const val KIND_ANSWER_CHUNK = "K5"
    private const val KIND_SETTLE_IM_START = "K6i"
    private const val KIND_SETTLE_EX_START = "K6e"
    private const val KIND_SETTLE_IM_END = "K7i"
    private const val KIND_SETTLE_EX_END = "K7e"

    private val lock = Any()

    /** 本轮时间零点（epoch ms）；0 = 尚未开轮。 */
    private var epoch = 0L

    /** 已打过的标记点（每轮重置）——流式每 delta 触发也只留首行。 */
    private var capped = HashSet<String>()

    /** 开新一轮：点发送 / 点继续那一刻。上一轮标记整体作废，避免新旧混淆。 */
    fun send() {
        val now = System.currentTimeMillis()
        synchronized(lock) {
            epoch = now
            capped = HashSet()
        }
        mark(KIND_SEND, "①发送")
        // TODO(debug) 取证（结案后删）：同一时刻武装逐帧几何采集（窗口 = 正文首帧前后各 24 帧）
        com.mine.minechat.feature.chat.message.FrameGeometryProbe.arm()
    }

    /** 思考内容首 delta 到达（思考卡开始长）。 */
    fun thinkingFirstChunk(len: Int) = mark(KIND_THINKING, "②思考首chunk(len=$len)")

    /** 思考结束 `Preview→Collapsed` —— **判别关键点之一**（正文是否与它同刻出现）。 */
    fun thinkingCollapsed(contentLen: Int) = mark(KIND_COLLAPSED, "③思考结束(len=$contentLen)")

    /** 助手正文气泡首次组合 —— **判别关键点之二**（与 ③ 的差 = 是否同帧）。 */
    fun answerFirstFrame(contentLen: Int) = mark(KIND_ANSWER, "④正文首帧(len=$contentLen)")

    /** 正文后续 chunk（看首帧之后还长了几次；只记第一次）。 */
    fun answerChunk(len: Int) = mark(KIND_ANSWER_CHUNK, "⑤正文后续chunk(len=$len)")

    /** `settle()` 开跑 —— 看它是否盖住整个动画期（配合 ⑥ 得追赶时长）。 */
    fun settleStart(explicit: Boolean) =
        mark(if (explicit) KIND_SETTLE_EX_START else KIND_SETTLE_IM_START,
            if (explicit) "⑥settle(explicit)开跑" else "⑥settle(隐式)开跑")

    /** `settle()` 收手（轮数 = 追赶轮次）。 */
    fun settleEnd(rounds: Int, explicit: Boolean) =
        mark(if (explicit) KIND_SETTLE_EX_END else KIND_SETTLE_IM_END,
            if (explicit) "⑦settle(explicit)收手(轮=$rounds)" else "⑦settle(隐式)收手(轮=$rounds)")

    /**
     * 打一个标记点：**按 [kind] 限流**（而非整串），输出含相对 [send] 的毫秒差。
     *
     * ⚠ 2026-10-13 事故：上一版把 `len=` 拼进限流键 ⇒ 同一事件因长度不同被当成两个事件，
     * 实测轮1 里 ②③ 各打了 **2 次**（`②(len=4)` 与 `②(len=61)` 键不同 ⇒ 双双放行）。
     * 限流键必须是**事件类型**；长度只是显示用的载荷。
     */
    private fun mark(kind: String, display: String) {
        val now = System.currentTimeMillis()
        val base: Long
        synchronized(lock) {
            if (epoch == 0L) return          // 未开轮（非本次复现）⇒ 静默，不污染日志
            if (!capped.add(kind)) return    // 本轮该事件已打过 ⇒ 静默
            base = epoch
        }
        val rel = now - base
        MineLog.w(TAG, String.format(Locale.US, "TIME %s  +%dms  (t=%d)", display, rel, now))
    }
}

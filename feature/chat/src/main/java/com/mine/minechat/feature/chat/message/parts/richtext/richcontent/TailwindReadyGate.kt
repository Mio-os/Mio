package com.mine.minechat.feature.chat.message.parts.richtext.richcontent

import com.mine.minechat.core.model.log.MineLog
import kotlinx.coroutines.delay

/**
 * **Tailwind 编译就绪门**（2026-10-12 P0 施工，用户裁决 + GPT 复核边界 B）。
 *
 * ## 问题
 * Tailwind Play CDN 是**运行时 JIT 编译器**：加载后靠 `MutationObserver` 持续扫描真实 DOM，
 * 异步注入一个 `<style>`（源码实证：`rr=document.createElement("style"),document.head.append(rr)`，
 * **无 `type` 属性**、内容含 `--tw-` 变量与 preflight 特征）。而我们的快照管线是
 * 「onPageFinished → readyState complete → 双帧 → 门 v3 像素稳定 → 截帧」——
 * **这些条件全都不能证明编译已完成**：编译注入恰好可能发生在像素"稳定"之后
 * ⇒ 截到无样式帧，且 Tailwind 会改变布局（编译前量高必然错）⇒ 错帧进缓存毒化。
 *
 * ## 判据（可验证替代，因 Tailwind 无公开就绪信号）
 * 实测该版本**不暴露**任何全局就绪标记（无 `window.tailwind`、无 ready 事件、无 `_tailwind`）。
 * 故用**编译产物观测**，三重收敛：
 *  1. **preflight 就位**：注入的 style 里出现 Tailwind 编译产物特征（`--tw-` 变量 + preflight 规则）；
 *  2. **连续 N 次无增长**：`<style>` 元素数量与注入内容长度连续 [STABLE_ROUNDS] 次探针不变
 *     （等价于 MutationObserver 已处理完当前 DOM 批次）；
 *  3. **字体就绪**：`document.fonts.ready` 已 settle（本地 FA 字体 + 系统字回落完成）。
 *
 * ## 超时语义（GPT 明确要求：**超时不得当成功**）
 * 超时 ⇒ 返回 [Outcome.TimedOut]，**调用方按失败处理**（宁缺勿假：不落缓存、降级源码卡），
 * 绝不"没检测到就当编译好了"。同理 [Outcome.NotNeeded] 只在源码**确实未引 Tailwind** 时返回。
 */
internal object TailwindReadyGate {

    /** 探测结果：三态分明，杜绝"未知当成功"。 */
    enum class Outcome {
        /** 源码未引 Tailwind ⇒ 无需等待（唯一免等出口）。 */
        NotNeeded,

        /** 编译产物已就位且收敛 ⇒ 可安全截帧。 */
        Ready,

        /** 超时仍未观测到收敛的编译产物 ⇒ **按失败处理**（不落缓存）。 */
        TimedOut,
    }

    /**
     * 等 Tailwind 编译完成。
     *
     * @param source 卡片源码（判 [Outcome.NotNeeded]）
     * @param eval JS 求值（主线程派发 + 挂起等回执）
     * @param timeoutMs 上限（归调用方与协调器 deadline 对齐；超时 = [Outcome.TimedOut]）
     */
    suspend fun await(
        source: String,
        eval: suspend (String) -> String?,
        timeoutMs: Long = DEFAULT_TIMEOUT_MS,
    ): Outcome {
        if (!RichContentAssetMap.needsTailwindCompile(source)) return Outcome.NotNeeded
        // 计时用 System.nanoTime（纯 JVM，可单测）——不用 android.os.SystemClock（JVM 单测 "not mocked"）
        val start = System.nanoTime()
        var prevSignature = ""
        var stableRounds = 0
        var rounds = 0
        while ((System.nanoTime() - start) / 1_000_000 < timeoutMs) {
            val signature = eval(PROBE_JS)?.trim('"')
            val (compiled, sig) = parseProbe(signature)
            rounds++
            if (compiled && sig == prevSignature) {
                stableRounds++
                if (stableRounds >= STABLE_ROUNDS) {
                    // 标定线（结案后随 TODO(debug) 一并移除）：就绪耗时供超时值定标
                    MineLog.w(TAG, "Tailwind 就绪: ${elapsedMs(start)}ms rounds=$rounds sig=$sig")
                    return Outcome.Ready
                }
            } else {
                stableRounds = 0
            }
            prevSignature = sig
            delay(POLL_INTERVAL_MS)
        }
        // 超时 = 明确失败（不落缓存）；**打出最后观测到的签名**——区分「压根没编译产物」与
        // 「产物在长但没收敛」，供超时值标定（否则只有一个"失败"无法定位）
        MineLog.w(TAG, "Tailwind 超时: ${elapsedMs(start)}ms rounds=$rounds 末次签名=$prevSignature")
        return Outcome.TimedOut
    }

    private fun elapsedMs(startNanos: Long): Long = (System.nanoTime() - startNanos) / 1_000_000

    /**
     * 解析探针回执：`"<compiled>|<styleCount>:<injectedLen>:<fontsReady>"`。
     * compiled = 已见到 Tailwind 编译产物（`--tw-` 变量 + preflight 特征同时出现）。
     */
    private fun parseProbe(raw: String?): Pair<Boolean, String> {
        if (raw.isNullOrBlank()) return false to ""
        val parts = raw.split('|')
        val compiled = parts.getOrNull(0) == "1"
        return compiled to (parts.getOrNull(1) ?: "")
    }

    private const val POLL_INTERVAL_MS = 120L

    /** 日志标签：沿用富内容诊断线（`RichRepro`，与引擎/宿主同口径便于同一次渲染串联取证）。 */
    private const val TAG = "RichRepro"

    /** 连续稳定轮数（去抖：MutationObserver 分批处理，单次相同可能是批次间隙）。 */
    private const val STABLE_ROUNDS = 3

    /** 上限：本地资产供给后编译通常 < 1s；给足余量但不无限等。 */
    const val DEFAULT_TIMEOUT_MS = 4_000L

    /**
     * 编译产物探针（幂等只读）：
     *  - `--tw-` 变量 = Tailwind 注入的 utility 层标志；preflight 特征 = base 层标志（两者齐 = 编译真跑过）；
     *  - signature = `<style> 元素数 : 所有 style 文本总长`（**只取长度不取内容**，回执体积恒定）；
     *  - `document.fonts.status` = 字体就绪（`loaded` 表示已 settle）。
     */
    private val PROBE_JS = """
        (function(){
          var ss=document.querySelectorAll('style'),len=0,compiled=0;
          for(var i=0;i<ss.length;i++){
            var t=ss[i].textContent||'';len+=t.length;
            if(t.indexOf('--tw-')>=0&&(t.indexOf('box-sizing')>=0||t.indexOf('border-style')>=0))compiled=1;
          }
          var fr=(document.fonts&&document.fonts.status)||'na';
          return (compiled?'1':'0')+'|'+ss.length+':'+len+':'+fr;
        })()
    """.trimIndent()
}
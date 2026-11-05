package com.mine.minechat.feature.chat.message.parts.richtext.richcontent

import com.mine.minechat.core.model.log.MineLog
import kotlinx.coroutines.delay

// Tailwind 编译就绪门：Play CDN 是运行时 JIT，onPageFinished/readyState/像素稳定均不能证明编译完成。
// 判据 = 编译产物观测三重收敛（preflight 特征 + 连续 N 次无增长 + 字体就绪）；超时 = 明确失败不落缓存。
internal object TailwindReadyGate {

    // 探测结果：三态分明，杜绝「未知当成功」。
    enum class Outcome {
        // 源码未引 Tailwind ⇒ 无需等待（唯一免等出口）。
        NotNeeded,

        // 编译产物已就位且收敛 ⇒ 可安全截帧。
        Ready,

        // 超时仍未观测到收敛 ⇒ 按失败处理（不落缓存）。
        TimedOut,
    }

    // 等 Tailwind 编译完成：source 判 NotNeeded；eval 为 JS 求值（主线程派发 + 挂起等回执）；超时 = TimedOut。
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
                    MineLog.w(TAG, "Tailwind 就绪: ${elapsedMs(start)}ms rounds=$rounds sig=$sig")
                    return Outcome.Ready
                }
            } else {
                stableRounds = 0
            }
            prevSignature = sig
            delay(POLL_INTERVAL_MS)
        }
        // 超时 = 明确失败（不落缓存）；打出最后观测到的签名，区分「没编译产物」与「产物在长但没收敛」。
        MineLog.w(TAG, "Tailwind 超时: ${elapsedMs(start)}ms rounds=$rounds 末次签名=$prevSignature")
        return Outcome.TimedOut
    }

    private fun elapsedMs(startNanos: Long): Long = (System.nanoTime() - startNanos) / 1_000_000

    // 解析探针回执："<compiled>|<styleCount>:<injectedLen>:<fontsReady>"；compiled = 已见 Tailwind 编译产物。
    private fun parseProbe(raw: String?): Pair<Boolean, String> {
        if (raw.isNullOrBlank()) return false to ""
        val parts = raw.split('|')
        val compiled = parts.getOrNull(0) == "1"
        return compiled to (parts.getOrNull(1) ?: "")
    }

    private const val POLL_INTERVAL_MS = 120L

    // 日志标签：沿用富内容诊断线（RichRepro，便于同一次渲染串联取证）。
    private const val TAG = "RichRepro"

    // 连续稳定轮数（去抖：MutationObserver 分批处理，单次相同可能是批次间隙）。
    private const val STABLE_ROUNDS = 3

    // 上限：本地资产供给后编译通常 < 1s；给足余量但不无限等。
    const val DEFAULT_TIMEOUT_MS = 4_000L

    // 编译产物探针（幂等只读）：--tw- 变量 + preflight 特征齐 = 编译真跑过；
    // signature = style 元素数:文本总长（只取长度）；document.fonts.status = 字体就绪。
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
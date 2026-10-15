package com.mine.minechat.feature.chat.message

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import com.mine.minechat.core.domain.prompt.regex.DisplayMacroEvaluator
import com.mine.minechat.core.model.ChatMessagePart
import com.mine.minechat.core.model.ChatRole
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext

/**
 * 换肤现算专用调度器：`Dispatchers.Default` 限 **2 路**——冷路径（换绑预设后整列气泡同时未命中）
 * 不允许把全部核占满（那会与流式生成/Markdown 解析抢 CPU，违反 §0.2/§0.3）。
 */
private val SkinDispatcher = Dispatchers.Default.limitedParallelism(2)

/** 追踪档（增长期）：距上次现算 ≥ 此时长才允许再算一版，否则等静默档——同 rememberHighlightedAsync 两档去抖。 */
private const val PERIOD_MS = 250L

/** 静默档：内容稳定满此时长才跑终版；增长期每帧的重启只取消一个 delay、零现算。 */
private const val SETTLE_MS = 50L

/**
 * 显示换肤的**异步**组合入口（[MessageBubble] 的唯一消费点；2026-10-08 显示换肤通道 v2 · D1）。
 *
 * 旧形态 = remember 里同步跑 [transformPartsCached] ⇒ 第三方预设的一条病态正则直接把主线程
 * 挂在组合期（实机实证：主线程 103% CPU + 8 条 ANR 的栈顶全是 `icu::RegexMatcher::MatchChunkAt`
 * ← `DisplayRegexTransformer` ← `Choreographer.doFrame`；见 design/功能/显示换肤通道v2/方案.md §2）。
 * 现形态与 [rememberHighlightedAsync]（代码高亮异步化）同族：
 *  - **同步零正则**：初值 = [skinnedPartsIfCached]（命中即上帧皮肤、未命中即原文）——组合期不跑正则；
 *  - **未命中先上屏**：初值已含未命中的原 part，皮肤由 `Dispatchers.Default` 侧补（≤300ms 补齐）；
 *  - **有界缓存**：[DisplayRegexPartCache] 逐 part 记忆化，滚回/前缀 part 命中即零成本；
 *  - **两档去抖**：流式期尾部 part 每 delta 变键 → 至多每 [PERIOD_MS] 刷一版 + 稳定后终版一次，
 *    避免「每帧一次全量现算」（取消只在挂起点生效，正则本身跑起来不可中断）。
 *
 * **不回落原文的流式续接**：判据的**两端都是原文**——「上一版上屏时的**输入原文**」是否本帧原文的纯前缀
 * （[sameSkinnedShape]），成立则继续显示上一版**皮肤**（流式尾泡视觉只落后一次去抖，不闪回素文本）。
 * 关键是**皮肤输出不参与判据**：它只是 f(原文) 的输出，量级可与原文差十几~几十倍，拿它比原文必然判 false
 * ⇒ 每个 delta 都回落素文本、屏上内容在 skin/raw 之间来回跳；气泡的 `animateContentSize` 再滞后一步，
 * 屏上就出现「高度是内容 5~6 倍、里面没有字」的空气泡（2026-10-09 台账 #33 实机实证：容器高/内容自然高
 * 比值最高 6.47、共 158 个时刻，与录屏无文字帧同一段窗口）。
 * 版本切换/换会话/内容被改写（非纯追加）一律判不兼容 → 回落原文，**绝不错版**；[LastShown] 按「皮肤世代」
 * （role/scriptsStamp/depth）remember ⇒ 脚本指纹或深度一变即失效，首帧回落原文重算；**宏指纹
 * （macroStamp）刻意不进世代键**——会话切换转场期（AnimatedContent 旧槽仍在屏 140ms）宏上下文已切到
 * 新会话，若世代键含它会让旧槽皮肤闪回素文本；宏变更由 LaunchedEffect 键兜底重算刷正。
 *
 * **settle 记账（2026-10-10 快照层）**：现算收尾把可缓存条目交 [skin] 柄（→ [DisplaySkinSnapshotStore]
 * 去抖落盘）；新聊天虚拟期经合成键 newchat 落盘（2026-10-14 治A，冷启动可提升免闪原文）、预览
 * （skin=null）只现算不落盘。
 *
 * 空脚本表 → 原列表实例直返（未绑预设/无显示脚本 = 零成本，同旧形态早退）。
 */
@Composable
internal fun rememberDisplaySkinnedParts(
    messageId: String,
    role: ChatRole,
    parts: List<ChatMessagePart>,
    depth: Int,
    skin: DisplaySkinHandle?,
    macroEvaluator: DisplayMacroEvaluator?,
): List<ChatMessagePart> {
    val scripts = skin?.scripts
    if (scripts.isNullOrEmpty()) return parts
    val scriptsStamp = skin.scriptsStamp
    val macroStamp = macroEvaluator?.contextStamp.orEmpty()
    // 皮肤世代内存活：规则指纹/深度/角色一变即重建 ⇒ 续接判据自动失效，首帧回落原文重算
    val lastShown = remember(role, scriptsStamp, depth) { LastShown() }
    var shown by remember(parts, role, scriptsStamp, depth) {
        val cached = skinnedPartsIfCached(role, parts, depth, scriptsStamp, macroStamp)
        val keep = lastShown.parts
        val keepRaw = lastShown.raw
        // 判据两端同为**原文**：上一版上屏时的输入原文 是否 本帧原文的纯前缀
        //（same 内联 keep/keepRaw 判空 ⇒ 此处智能转换非空，无需 !!）
        val same = cached.missing > 0 && keep != null && keepRaw != null && sameSkinnedShape(keepRaw, parts)
        val initial = if (same) keep else cached.parts
        lastShown.parts = initial
        lastShown.raw = if (same) keepRaw else parts
        mutableStateOf(initial)
    }
    // 现算节流计时器：无键 remember（跨内容变更存活；离开组合自然重置，0 = 首见即算）
    val lastComputeAt = remember { mutableLongStateOf(0L) }
    LaunchedEffect(parts, role, scriptsStamp, depth, macroStamp) {
        val cached = skinnedPartsIfCached(role, parts, depth, scriptsStamp, macroStamp)
        if (cached.missing == 0) {
            shown = cached.parts
            lastShown.parts = cached.parts
            lastShown.raw = parts
            return@LaunchedEffect
        }
        val sinceComputeMs = (System.nanoTime() - lastComputeAt.longValue) / 1_000_000
        if (sinceComputeMs < PERIOD_MS) delay(SETTLE_MS) // 增长期重启只付一个 delay 的取消
        val built = withContext(SkinDispatcher) {
            transformPartsCached(role, parts, depth, scripts, scriptsStamp, macroStamp, macroEvaluator)
        }
        // 计算期间键若已变，本效应在 withContext 返回处被取消 → 下列写入不执行（旧结果不回写屏）
        lastComputeAt.value = System.nanoTime()
        shown = built.parts
        lastShown.parts = built.parts
        lastShown.raw = parts
        // settle 记账：可缓存条目 → 磁盘快照仓（2s 尾随去抖原子写）
        //（skin 已由上方 scripts 非空早退保证非空）
        skin.recordSettled(messageId, role, depth, macroStamp, parts, built.fresh)
    }
    return shown
}

/** 世代内存活的「已上屏值」holder：非 Compose 态（不触发重组，只作下一键初值参考）。
 * [parts] = 上屏结果（可能是皮肤），[raw] = 产出它的**输入原文**；**判据只认 [raw]**（同源才可比）。 */
private class LastShown {
    var parts: List<ChatMessagePart>? = null
    var raw: List<ChatMessagePart>? = null
}
/**
 * 前缀兼容判定（流式续接判据，纯函数、可单测）：同长度 + 前 n-1 个 part **同实例** + 尾 part
 * **是纯追加**（同类型且新文本以旧文本为前缀）。
 *
 * 前段同实例 = 这些 part 来自同一批缓存条目（内容未变）；尾 part 纯追加 = 流式增长的唯一形态
 * ⇒ 上一版皮肤只是「少了最后一帧 delta」，继续显示安全且视觉连续。**版本切换 / 换会话 / 内容被改写**
 * （非纯追加）一律判不兼容 → 回落原文，绝不错版。
 */
internal fun sameSkinnedShape(prev: List<ChatMessagePart>, next: List<ChatMessagePart>): Boolean {
    if (prev.size != next.size || next.isEmpty()) return false
    for (i in 0 until next.size - 1) if (prev[i] !== next[i]) return false
    return tailExtends(prev.last(), next.last())
}

/** 尾 part 是否为纯追加：同类型 + 可换肤文本类 + 新文本以旧文本为前缀（非文本类保守不续接）。 */
private fun tailExtends(prev: ChatMessagePart, next: ChatMessagePart): Boolean {
    if (prev::class != next::class) return false
    val before = prev.skinnableText() ?: return false
    val after = next.skinnableText() ?: return false
    return after.startsWith(before)
}

/** 可被显示换肤的文本字段（与 DisplayRegexTransformer 的 Text/Thinking 两分支一致）。 */
private fun ChatMessagePart.skinnableText(): String? = when (this) {
    is ChatMessagePart.Text -> content
    is ChatMessagePart.Thinking -> content
    else -> null
}
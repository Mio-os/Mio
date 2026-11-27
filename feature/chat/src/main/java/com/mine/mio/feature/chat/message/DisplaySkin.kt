package com.mine.mio.feature.chat.message

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.snapshotFlow
import androidx.compose.foundation.lazy.LazyListState
import com.mine.mio.core.model.ChatMessage
import kotlinx.coroutines.flow.collectLatest
import com.mine.mio.feature.chat.message.parts.LocalFinishingReplies
import com.mine.mio.core.contentui.render.loadMarkdownArtifact
import com.mine.mio.core.domain.prompt.regex.DisplayMacroEvaluator
import com.mine.mio.core.model.ChatMessagePart
import com.mine.mio.core.model.ChatRole
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext

internal val LocalThinkingSkin =
    compositionLocalOf<@Composable (ChatMessagePart.Thinking) -> String> { { it.content } }

// 换肤现算专用调度器：限 2 路，避免冷路径占满全部核与流式生成抢 CPU。
private val SkinDispatcher = com.mine.mio.core.contentui.ContentPreparationDispatcher

// 追踪档（增长期）：距上次现算 ≥ 此时长才允许再算一版。
private const val PERIOD_MS = 250L

// 静默档：内容稳定满此时长才跑终版。
private const val SETTLE_MS = 50L

// 显示换肤的异步组合入口：初值零正则查缓存（原文先上屏），未命中由后台现算补齐，两档去抖控频。
// 流式续接：上一版输入原文是本帧纯前缀时继续显示旧皮肤，不闪回素文本；非纯追加一律回落原文。
@Composable
internal fun rememberDisplaySkinnedParts(
    messageId: String,
    role: ChatRole,
    parts: List<ChatMessagePart>,
    depth: Int,
    skin: DisplaySkinHandle?,
    macroEvaluator: DisplayMacroEvaluator?,
    includeThinking: Boolean = true,
    markdownLatex: Boolean? = null,
    freeze: Boolean? = null,
    sourceFinished: Boolean = true,
): List<ChatMessagePart> {
    val scripts = skin?.scripts
    if (scripts.isNullOrEmpty()) return parts
    val scriptsStamp = skin.scriptsStamp
    val effectiveDepth = skin.canonicalDepth(depth)
    val macroStamp = macroEvaluator?.contextStamp.orEmpty()
    val presentation = if (freeze == null) null else remember(messageId) { PresentedSkin() }
    // 皮肤世代内存活：规则指纹/等价深度区间/角色一变即重建 ⇒ 未跨规则边界的 depth+1 不清状态、零重算
    val lastShown = remember(role, scriptsStamp, effectiveDepth, macroStamp) { LastShown() }
    val draft = remember(messageId, role, scriptsStamp, effectiveDepth, macroStamp) { DisplayRegexDraft() }
    val cached = remember(parts, role, scriptsStamp, effectiveDepth, macroStamp, includeThinking) {
        skinnedPartsIfCached(role, parts, effectiveDepth, scriptsStamp, macroStamp, includeThinking)
    }
    var shown by remember(cached) {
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
    LaunchedEffect(parts, role, scriptsStamp, effectiveDepth, macroStamp, includeThinking, markdownLatex, freeze, sourceFinished) {
        if (freeze == true || cached.missing == 0) return@LaunchedEffect
        val sinceComputeMs = (System.nanoTime() - lastComputeAt.longValue) / 1_000_000
        if (!sourceFinished && sinceComputeMs < PERIOD_MS) delay(PERIOD_MS - sinceComputeMs)
        val built = withContext(SkinDispatcher) {
            transformPartsCached(role, parts, effectiveDepth, scripts, scriptsStamp, macroStamp, macroEvaluator, includeThinking, sourceFinished, draft)
                .also { result ->
                    if (markdownLatex != null) result.fresh.forEach { fresh ->
                        val rendered = fresh.part as? ChatMessagePart.Text
                        if (rendered != null && rendered != parts[fresh.index] && rendered.content.isNotBlank()) {
                            loadMarkdownArtifact(rendered.content, markdownLatex)
                        }
                    }
                }
        }
        // 计算期间键若已变，本效应在 withContext 返回处被取消 → 下列写入不执行（旧结果不回写屏）
        lastComputeAt.longValue = System.nanoTime()
        shown = built.parts
        lastShown.parts = built.parts
        lastShown.raw = parts
        // settle 记账：可缓存条目 → 磁盘快照仓（2s 尾随去抖原子写）
        //（skin 已由上方 scripts 非空早退保证非空）
        skin.recordSettled(messageId, role, effectiveDepth, macroStamp, parts, built.fresh)
    }
    val presented = if (freeze == true) presentation?.parts ?: shown else shown
    if (freeze == false && presentation != null) SideEffect { presentation.parts = presented }
    return presented
}

// 滚动窗只为已换肤的正文补热，精确沿用条目的深度和宏指纹；原文由装载入口处理。
@Composable
internal fun PreheatSkinnedBodyWindow(
    listState: LazyListState,
    messages: List<ChatMessage>,
    rows: List<MessageReadRow>,
    skin: DisplaySkinHandle?,
    macroStamp: String,
    latex: Boolean,
    newerCount: Int,
    generating: Boolean,
) {
    if (skin == null || skin.scripts.isEmpty()) return
    val latestMessages by rememberUpdatedState(messages)
    val latestRows by rememberUpdatedState(rows)
    val liveId = messages.lastOrNull()?.takeIf { generating && newerCount == 0 && it.role == ChatRole.Assistant }?.id
    val finishing = LocalFinishingReplies.current
    LaunchedEffect(listState, skin, macroStamp, latex, messages.size, newerCount, liveId, finishing) {
        snapshotFlow {
            val firstIndex = listState.firstVisibleItemIndex
            val key = listState.layoutInfo.visibleItemsInfo.firstOrNull { it.index == firstIndex }?.key as? String
                ?: return@snapshotFlow 0
            readAnchorIndex(messageIdForReadKey(key), firstIndex, latestRows, latestMessages).coerceAtLeast(0) / 4
        }.collectLatest { band ->
            val window = latestMessages
            withContext(SkinDispatcher) {
                for (index in (band * 4 - 4).coerceAtLeast(0) until (band * 4 + 12).coerceAtMost(window.size)) {
                    val message = window[index]
                    if (message.id == liveId || message.id in finishing) continue
                    val depth = skin.canonicalDepth(window.lastIndex - index + newerCount)
                    message.parts.forEach { part ->
                        if (part is ChatMessagePart.Text) {
                            val key = DisplayRegexPartCache.Key(message.role, depth, skin.scriptsStamp, macroStamp, part)
                            val product = DisplayRegexPartCache.get(key) as? ChatMessagePart.Text
                            if (product != null && product.content != part.content && product.content.isNotBlank()) {
                                loadMarkdownArtifact(product.content, latex)
                            }
                        }
                    }
                }
            }
        }
    }
}

// 世代内存活的已上屏值 holder：非 Compose 态；raw 为产出上屏结果的输入原文，续接判据只认 raw。
private class LastShown {
    var parts: List<ChatMessagePart>? = null
    var raw: List<ChatMessagePart>? = null
}

private class PresentedSkin { var parts: List<ChatMessagePart>? = null }
// 前缀兼容判定（流式续接判据）：同长度 + 前 n-1 个 part 同实例 + 尾 part 纯追加。
internal fun sameSkinnedShape(prev: List<ChatMessagePart>, next: List<ChatMessagePart>): Boolean {
    if (prev.size != next.size || next.isEmpty()) return false
    for (i in 0 until next.size - 1) if (prev[i] !== next[i]) return false
    return tailExtends(prev.last(), next.last())
}

// 尾 part 是否为纯追加：同类型 + 可换肤文本 + 新文本以旧文本为前缀。
private fun tailExtends(prev: ChatMessagePart, next: ChatMessagePart): Boolean {
    if (prev::class != next::class) return false
    val before = prev.skinnableText() ?: return false
    val after = next.skinnableText() ?: return false
    return after.startsWith(before)
}

// 可被显示换肤的文本字段（Text/Thinking 两分支）。
private fun ChatMessagePart.skinnableText(): String? = when (this) {
    is ChatMessagePart.Text -> content
    is ChatMessagePart.Thinking -> content
    else -> null
}

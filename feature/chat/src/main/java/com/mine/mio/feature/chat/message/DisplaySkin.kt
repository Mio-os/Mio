package com.mine.mio.feature.chat.message

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.snapshotFlow
import androidx.compose.foundation.lazy.LazyListState
import com.mine.mio.core.model.ChatMessage
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.conflate
import com.mine.mio.feature.chat.message.parts.LocalFinishingReplies
import com.mine.mio.core.contentui.render.loadMarkdownArtifact
import com.mine.mio.core.domain.prompt.regex.DisplayMacroEvaluator
import com.mine.mio.core.model.ChatMessagePart
import com.mine.mio.core.model.ChatRole
import kotlinx.coroutines.withContext

internal val LocalThinkingSkin =
    compositionLocalOf<@Composable (ChatMessagePart.Thinking) -> String> { { it.content } }

// 换肤现算专用调度器：限 2 路，避免冷路径占满全部核与流式生成抢 CPU。
private val SkinDispatcher = com.mine.mio.core.contentui.ContentPreparationDispatcher

private data class SkinJobInput(
    val parts: List<ChatMessagePart>,
    val missing: Int,
    val frozen: Boolean,
    val sourceFinished: Boolean,
    val markdownLatex: Boolean?,
    val macroEvaluator: DisplayMacroEvaluator?,
)

// 显示换肤的异步组合入口：初值零正则查缓存（原文先上屏），未命中由单槽 Conflated 后台流水线实时补齐。
// 绝不因新 token 到达取消在途计算（杜绝取消饥饿）；流式续接仅在纯前缀追加时沿用上一版皮肤，非纯追加立即回落。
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
    val lastShown = remember(messageId, role, scriptsStamp, effectiveDepth, macroStamp, includeThinking) { LastShown() }
    val draft = remember(messageId, role, scriptsStamp, effectiveDepth, macroStamp, includeThinking) { DisplayRegexDraft() }
    val computedState = remember(messageId, role, scriptsStamp, effectiveDepth, macroStamp, includeThinking) {
        mutableStateOf<List<ChatMessagePart>?>(null)
    }
    val cached = remember(parts, role, scriptsStamp, effectiveDepth, macroStamp, includeThinking) {
        skinnedPartsIfCached(role, parts, effectiveDepth, scriptsStamp, macroStamp, includeThinking)
    }
    val latestInput by rememberUpdatedState(
        SkinJobInput(parts, cached.missing, freeze == true, sourceFinished, markdownLatex, macroEvaluator),
    )
    LaunchedEffect(messageId, role, scriptsStamp, effectiveDepth, macroStamp, includeThinking) {
        snapshotFlow { latestInput }
            .conflate()
            .collect { job ->
                if (job.frozen || job.missing == 0) return@collect
                val built = withContext(SkinDispatcher) {
                    transformPartsCached(
                        role, job.parts, effectiveDepth, scripts, scriptsStamp, macroStamp,
                        job.macroEvaluator, includeThinking, job.sourceFinished, draft,
                    ).also { result ->
                        if (job.markdownLatex != null) result.fresh.forEach { fresh ->
                            val rendered = fresh.part as? ChatMessagePart.Text
                            if (rendered != null && rendered != job.parts[fresh.index] && rendered.content.isNotBlank()) {
                                loadMarkdownArtifact(rendered.content, job.markdownLatex)
                            }
                        }
                    }
                }
                lastShown.parts = built.parts
                lastShown.raw = job.parts
                computedState.value = built.parts
                // settle 记账：可缓存条目 → 磁盘快照仓（2s 尾随去抖原子写）
                skin.recordSettled(messageId, role, effectiveDepth, macroStamp, job.parts, built.fresh)
            }
    }
    val shown = if (cached.missing == 0) {
        cached.parts
    } else {
        val computed = computedState.value
        val keepRaw = lastShown.raw
        if (computed != null && keepRaw != null && sameSkinnedShape(keepRaw, parts)) computed else cached.parts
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

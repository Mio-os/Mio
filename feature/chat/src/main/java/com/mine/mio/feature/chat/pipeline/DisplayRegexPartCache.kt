package com.mine.mio.feature.chat.pipeline

import com.mine.mio.core.domain.prompt.regex.DisplayMacroEvaluator
import com.mine.mio.core.domain.prompt.regex.DisplayRegexTransformer
import com.mine.mio.core.model.ChatMessagePart
import com.mine.mio.core.model.ChatRole
import com.mine.mio.core.model.cache.WeightedLruCache
import com.mine.mio.core.model.RegexScript

// 显示正则换肤的逐 part 结果缓存（L2）：按 part 记忆化，流式期每帧只现算尾部 part，命中直返上帧结果。
// 键 = part + 脚本指纹 + 宏指纹 + role/depth（值语义，可整体投影进磁盘快照条目）。
internal object DisplayRegexPartCache {

    // 条目数上限：约两屏消息的 part 总量级，满逐出最久未用。
    internal const val MAX_ENTRIES = 256

    // 缓存键：两指纹 + role/depth + part，全值语义，可投影进磁盘条目。
    internal data class Key(
        val role: ChatRole,
        val depth: Int,
        val scriptsStamp: String,
        val macroStamp: String,
        val part: ChatMessagePart,
    )

    private val store = WeightedLruCache<Key, ChatMessagePart>(MAX_ENTRIES, 8L * 1024 * 1024) { key, value ->
        2L * (key.part.cacheTextLength() + value.cacheTextLength() + key.scriptsStamp.length + key.macroStamp.length) + 128L
    }

    fun get(key: Key): ChatMessagePart? = store.get(key)

    fun put(key: Key, value: ChatMessagePart) = store.put(key, value)

    /** 切换远端节点时清掉跨节点正则换肤内存缓存。 */
    fun clear() = store.clear()

    // 测试专用：清空缓存。
    fun clearForTest() = clear()
}

// 从脚本表的 minDepth / maxDepth 提取全部状态翻转边界点（升序去重）：
// 同一等价深度区间内的所有楼层（如 V19.5 中 depth >= 6 的全部老楼层）共享同一规范代表深度，
// 发新消息引起全列 depth+1 时，未跨边界的旧消息 100% 命中缓存、零重算。
internal fun computeDepthBoundaries(scripts: List<RegexScript>): IntArray {
    if (scripts.isEmpty()) return IntArray(0)
    val points = HashSet<Int>()
    for (s in scripts) {
        if (s.disabled) continue
        val min = s.minDepth
        if (min != null && min > 0) points += min
        val max = s.maxDepth
        if (max != null && max >= 0) points += max + 1
    }
    if (points.isEmpty()) return IntArray(0)
    return points.toIntArray().apply { sort() }
}

internal fun canonicalDepth(depth: Int, boundaries: IntArray): Int {
    if (depth <= 0 || boundaries.isEmpty()) return 0
    var bucket = 0
    for (b in boundaries) {
        if (b <= depth) bucket = b else break
    }
    return bucket
}

internal fun canonicalDepth(depth: Int, scripts: List<RegexScript>): Int =
    canonicalDepth(depth, computeDepthBoundaries(scripts))

// transformPartsCached 的产物：换肤后的 parts + 本次现算出的条目（落盘记账用）。
internal class CachedSkinParts(val parts: List<ChatMessagePart>, val fresh: List<FreshSkinPart>)

// 本次现算的未命中条目：index 为原 parts 内下标。
internal class FreshSkinPart(val index: Int, val part: ChatMessagePart, val cacheable: Boolean)

// transformParts 的缓存版（SkinDispatcher 侧唯一入口）：逐 part 查缓存，未命中才现算并按 cacheable 写回。
internal fun transformPartsCached(
    role: ChatRole,
    parts: List<ChatMessagePart>,
    depth: Int,
    scripts: List<RegexScript>,
    scriptsStamp: String,
    macroStamp: String,
    macroEvaluator: DisplayMacroEvaluator? = null,
    includeThinking: Boolean = true,
    sourceFinished: Boolean = true,
    draft: DisplayRegexDraft? = null,
): CachedSkinParts {
    if (scripts.isEmpty()) return CachedSkinParts(parts, emptyList())
    val effectiveDepth = canonicalDepth(depth, scripts)
    val macroEval = macroEvaluator?.let { ev -> { text: String -> ev.eval(text) } }
    val out = ArrayList<ChatMessagePart>(parts.size)
    val fresh = mutableListOf<FreshSkinPart>()
    parts.forEachIndexed { index, part ->
        if (!part.isSkinnable(includeThinking)) {
            out += part
            return@forEachIndexed
        }
        val key = DisplayRegexPartCache.Key(role, effectiveDepth, scriptsStamp, macroStamp, part)
        val stable = sourceFinished || index < parts.lastIndex || (part is ChatMessagePart.Thinking && part.finishedAt != null)
        val shared = DisplayRegexPartCache.get(key)
        val cached = shared ?: draft?.get(index, key)
        if (cached != null) {
            out += cached
            if (shared == null && stable) {
                DisplayRegexPartCache.put(key, cached)
                fresh += FreshSkinPart(index, cached, true)
            }
        } else {
            val computed = DisplayRegexTransformer.transformPartResult(
                role, part, effectiveDepth, scripts, macroEval = macroEval,
            )
            if (computed.cacheable) {
                if (stable) DisplayRegexPartCache.put(key, computed.part) else draft?.put(index, key, computed.part)
            }
            out += computed.part
            fresh += FreshSkinPart(index, computed.part, computed.cacheable && stable)
        }
    }
    return CachedSkinParts(out, fresh)
}

// 同步 best-effort 换肤结果：命中 part 已是皮肤实例、未命中 part 仍为原实例，missing 为未命中数。
internal class SkinnedParts(val parts: List<ChatMessagePart>, val missing: Int)

// 主线程侧零正则缓存查询：命中给上帧皮肤，未命中给原 part 先上屏，未命中数交调用方决定是否派后台现算。
internal fun skinnedPartsIfCached(
    role: ChatRole,
    parts: List<ChatMessagePart>,
    depth: Int,
    scriptsStamp: String,
    macroStamp: String,
    includeThinking: Boolean = true,
): SkinnedParts {
    var missing = 0
    val out = parts.map { part ->
        if (!part.isSkinnable(includeThinking)) return@map part
        DisplayRegexPartCache.get(DisplayRegexPartCache.Key(role, depth, scriptsStamp, macroStamp, part))
            ?: run {
                missing++
                part
            }
    }
    return SkinnedParts(out, missing)
}

private fun ChatMessagePart.isSkinnable(includeThinking: Boolean): Boolean =
    this is ChatMessagePart.Text || (includeThinking && this is ChatMessagePart.Thinking)

private fun ChatMessagePart.cacheTextLength(): Int = when (this) {
    is ChatMessagePart.Text -> content.length
    is ChatMessagePart.Thinking -> content.length
    else -> 0
}

internal class DisplayRegexDraft {
    private val values = HashMap<Int, Pair<DisplayRegexPartCache.Key, ChatMessagePart>>()
    @Synchronized fun get(index: Int, key: DisplayRegexPartCache.Key): ChatMessagePart? = values[index]?.takeIf { it.first == key }?.second
    @Synchronized fun put(index: Int, key: DisplayRegexPartCache.Key, value: ChatMessagePart) { values[index] = key to value }
}

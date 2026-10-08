package com.mine.minechat.feature.chat.message

import com.mine.minechat.core.domain.prompt.regex.DisplayMacroEvaluator
import com.mine.minechat.core.domain.prompt.regex.DisplayRegexTransformer
import com.mine.minechat.core.model.ChatMessagePart
import com.mine.minechat.core.model.ChatRole
import com.mine.minechat.core.model.RegexScript

/**
 * 显示正则换肤的**逐 part 结果缓存**（2026-10-07 性能工程：流式换肤从 O(parts)/帧 → O(1)/帧）。
 *
 * 背景：装有显示脚本时，流式每帧 [MessageBubble] 的 remember 重跑全量变换——对整条消息的
 * **所有** parts 重新执行正则，而流式增长只发生在尾部 part，前缀 parts 输入逐帧恒等
 * （内容/类型/路由/脚本/宏上下文全不变）⇒ 结果恒等 ⇒ 重复计算纯浪费。本缓存按 part 记忆化：
 * 命中直返上帧结果，未命中才现算（经 [DisplayRegexTransformer.transformPart]，transformParts
 * 的逐 part 拆分）。流式期每帧只现算尾部 1 个 part；滚回冷重组（新 part 实例、结构相等）照样命中。
 *
 * **键的完备性**（影响变换结果的全部输入；缺任何一项 = 静默旧皮 bug）：
 *  - [ChatMessagePart]：data class 结构相等 = 内容 + **part 类型**——类型进键防「同内容异类型撞键」
 *    （Text/Thinking 的 placement 路由不同）；流式期 parts 为同实例（列表拷贝复用元素）⇒ 恒等快路径；
 *  - 脚本表 [List]&lt;[RegexScript]&gt;：data class 全值字段，结构相等 + 序——改/增/删/换序任一
 *    → 键变 → 该 part 失效重算（用户改脚本后的下一帧付一次全量，等价于改前的一帧，无感）；
 *  - [role] + [depth]：placement 路由与深度窗口的输入；
 *  - [DisplayMacroEvaluator] **实例恒等**（非结构相等——它非 data class；实例身份稳定是其 KDoc
 *    自述设计性质）：换实例（切会话重建宏上下文）⇒ 键变重算，保守正确；同实例跨帧 ⇒ 命中。
 *
 * **宏定格语义（2026-10-07 立档的行为变化）**：替换串带动态宏（`{{random}}` 类）的脚本，该 part
 * 的宏求值结果在**首次变换时定格**（旧形态 = 流式每帧重掷、视觉闪烁）。确定性宏（{{char}}/{{user}}/
 * {{timeDiff}} 等同上下文恒定者）不受影响；方案 B 档案不回改，语义变更记录于 KDoc + 性能文档 + ChangeLogs。
 *
 * 并发（2026-10-08 显示换肤通道 v2 起为**真并发**，synchronized 由防御性契约升级为硬契约）：
 * 主线程走 [skinnedPartsIfCached]（同步 best-effort 查缓存、零正则），`Dispatchers.Default` 侧走
 * [transformPartsCached]（现算 + 写回）——两者经本对象的锁互斥。LRU 上限 [MAX_ENTRIES]：条目 =
 * 键引用（part/脚本/求值器均为既有对象的引用，无拷贝）+ 变换后 part（与原 part 同量级），内存有界。
 * 空脚本表**不经此缓存**（MessageBubble 侧零成本短路先行；本文件入口 [transformPartsCached] 亦有同款守卫）。
 */
internal object DisplayRegexPartCache {

    /** 条目数上限：约两屏消息的 part 总量级；满逐出最久未用。 */
    internal const val MAX_ENTRIES = 256

    /**
     * 键（internal：同模块的 [transformPartsCached] 入口要构造/查询，模块外不可见）：
     * [DisplayMacroEvaluator] 用实例恒等（非 data class，无结构相等语义——equals 即 Object
     * 同一性）；[ChatMessagePart]/[RegexScript] 为 data class 结构相等。见对象 KDoc「键的完备性」。
     */
    internal data class Key(
        val role: ChatRole,
        val depth: Int,
        val scripts: List<RegexScript>,
        val macroEvaluator: DisplayMacroEvaluator?,
        val part: ChatMessagePart,
    )

    // accessOrder=true：get 也刷新新鲜度，实现真 LRU 逐出
    private val store = object : LinkedHashMap<Key, ChatMessagePart>(MAX_ENTRIES + 1, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<Key, ChatMessagePart>): Boolean = size > MAX_ENTRIES
    }

    fun get(key: Key): ChatMessagePart? = synchronized(store) { store[key] }

    fun put(key: Key, value: ChatMessagePart) = synchronized(store) { store[key] = value }

    /** 测试专用：清空（单测互不污染）。 */
    fun clearForTest() = synchronized(store) { store.clear() }
}

/**
 * [DisplayRegexTransformer.transformParts] 的缓存版（异步现算路径，`Dispatchers.Default` 侧唯一入口）：
 * 空表原列表实例直返（与通道侧守卫同款）；非空逐 part 查 [DisplayRegexPartCache]，未命中才现算并写回
 * （含「无变化保原实例」的恒等条目——后续帧零现算）。输出与 transformParts 逐字节等价
 * （DisplayRegexPartCacheTest 对拍锁定），差别只在「哪一帧、哪个线程付现算」。
 */
internal fun transformPartsCached(
    role: ChatRole,
    parts: List<ChatMessagePart>,
    depth: Int,
    scripts: List<RegexScript>,
    macroEvaluator: DisplayMacroEvaluator?,
): List<ChatMessagePart> {
    if (scripts.isEmpty()) return parts
    val macroEval = macroEvaluator?.let { ev -> { text: String -> ev.eval(text) } }
    return parts.map { part ->
        val key = DisplayRegexPartCache.Key(role, depth, scripts, macroEvaluator, part)
        DisplayRegexPartCache.get(key)
            ?: DisplayRegexTransformer.transformPart(role, part, depth, scripts, macroEval = macroEval)
                .also { DisplayRegexPartCache.put(key, it) }
    }
}

/**
 * 同步 best-effort 换肤结果：命中 part 已是皮肤实例、未命中 part 仍为原实例（[missing] = 未命中数）。
 */
internal class SkinnedParts(val parts: List<ChatMessagePart>, val missing: Int)

/**
 * 主线程侧的**零正则**缓存查询（异步换肤的首帧初值来源，见 DisplaySkin.kt）：
 * 逐 part 查 [DisplayRegexPartCache]——命中给上帧皮肤，未命中给原 part（**原文先上屏**），
 * 未命中数交调用方决定是否派后台现算。不查脚本路由也不跑正则，故可在组合期直接调用。
 */
internal fun skinnedPartsIfCached(
    role: ChatRole,
    parts: List<ChatMessagePart>,
    depth: Int,
    scripts: List<RegexScript>,
    macroEvaluator: DisplayMacroEvaluator?,
): SkinnedParts {
    if (scripts.isEmpty()) return SkinnedParts(parts, 0)
    var missing = 0
    val out = parts.map { part ->
        val key = DisplayRegexPartCache.Key(role, depth, scripts, macroEvaluator, part)
        DisplayRegexPartCache.get(key) ?: run {
            missing++
            part
        }
    }
    return SkinnedParts(out, missing)
}

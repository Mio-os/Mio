package com.mine.minechat.feature.chat.message

import com.mine.minechat.core.domain.prompt.regex.DisplayMacroEvaluator
import com.mine.minechat.core.domain.prompt.regex.DisplayRegexTransformer
import com.mine.minechat.core.model.ChatMessagePart
import com.mine.minechat.core.model.ChatRole
import com.mine.minechat.core.model.cache.SynchronizedLruCache
import com.mine.minechat.core.model.RegexScript

/**
 * 显示正则换肤的**逐 part 结果缓存**（L2，2026-10-07 性能工程：流式换肤从 O(parts)/帧 → O(1)/帧；
 * 2026-10-10 快照层：键改**持久指纹**，成为 [DisplaySkinSnapshotStore] 磁盘仓的跨进程镜像源）。
 *
 * 背景：装有显示脚本时，流式每帧 [MessageBubble] 的 remember 重跑全量变换——对整条消息的
 * **所有** parts 重新执行正则，而流式增长只发生在尾部 part，前缀 parts 输入逐帧恒等
 * （内容/类型/路由/脚本/宏上下文全不变）⇒ 结果恒等 ⇒ 重复计算纯浪费。本缓存按 part 记忆化：
 * 命中直返上帧结果，未命中才现算（经 [DisplayRegexTransformer.transformPartResult]）。
 * 流式期每帧只现算尾部 1 个 part；滚回冷重组（新 part 实例、结构相等）照样命中。
 *
 * **键的完备性**（影响变换结果的全部输入；缺任何一项 = 静默旧皮 bug）：
 *  - [ChatMessagePart]：data class 结构相等 = 内容 + **part 类型**——类型进键防「同内容异类型撞键」
 *    （Text/Thinking 的 placement 路由不同）；流式期 parts 为同实例（列表拷贝复用元素）⇒ 恒等快路径；
 *    内容指纹即藏在 part 的结构相等里（消息被编辑 ⇒ 键不匹配 ⇒ 失效重算，磁盘条目无需另存内容摘要）；
 *  - [scriptsStamp]：脚本表**全值字段**指纹（[com.mine.minechat.core.domain.prompt.regex.DisplaySkinFingerprints]
 *    编码所有字段）——改/增/删/换序/启停任一 → 键变 → 该 part 失效重算；
 *  - [role] + [depth]：placement 路由与深度窗口的输入；
 *  - [macroStamp]：确定性宏上下文指纹（五值摘要，见求值器 [DisplayMacroEvaluator.contextStamp]）——
 *    值指纹而非实例身份：改助手名/档案/模型/会话 ⇒ 即时重算；纯重组/Home 往返/重启 ⇒ 命中。
 *
 * **宏定格语义（2026-10-10 快照层定稿）**：替换串宏的求值结果在**烘焙时定格**——确定性宏
 * （{{char}}/{{user}}/{{persona}}/{{model}}/{{chatId}}）改上下文 → 指纹变 → 重算刷新；动态宏
 * （{{random}}/{{lastMessage}}/{{timeDiff}}）定格于首次变换、跨往返跨重启不重掷（比旧「进程内
 * 定格」一致性更强）。方案 B 档案不回改，语义见 design/功能/显示换肤快照/方案.md D3。
 *
 * **可缓存性（方案 D4）**：现算产物经 [DisplayRegexTransformer.transformPartResult] 带
 * `cacheable`——总耗时停链（时序依赖）不入缓存不落盘；其余降级（INPUT/OUTPUT/SLOW）产物
 * 确定 ⇒ 照常入缓存（否则热进程的慢跳过皮肤永远进不了缓存，快照层空转）。
 *
 * 并发（真并发，synchronized 为硬契约）：主线程走 [skinnedPartsIfCached]（同步 best-effort 查
 * 缓存、零正则），`SkinDispatcher` 侧走 [transformPartsCached]（现算 + 写回），
 * [DisplaySkinSnapshotStore.promote]（IO 线程）也写本表——三者经 [SynchronizedLruCache] 锁互斥。
 * LRU 上限 [MAX_ENTRIES]：约两屏消息的 part 总量级；空脚本表**不经此缓存**（DisplaySkin 侧
 * 零成本短路先行；本文件入口 [transformPartsCached] 亦有同款守卫）。
 */
internal object DisplayRegexPartCache {

    /** 条目数上限：约两屏消息的 part 总量级；满逐出最久未用（与磁盘仓每会话 256 帽对齐）。 */
    internal const val MAX_ENTRIES = 256

    /**
     * 键（internal：本模块的 [transformPartsCached] 入口与磁盘仓提升要构造/查询）：
     * 两指纹 + role + depth + part 全部是值语义 ⇒ 键可整体投影进磁盘条目（快照层的前提）。
     * 见对象 KDoc「键的完备性」。
     */
    internal data class Key(
        val role: ChatRole,
        val depth: Int,
        val scriptsStamp: String,
        val macroStamp: String,
        val part: ChatMessagePart,
    )

    private val store = SynchronizedLruCache<Key, ChatMessagePart>(MAX_ENTRIES)

    fun get(key: Key): ChatMessagePart? = store.get(key)

    fun put(key: Key, value: ChatMessagePart) = store.put(key, value)

    /** 测试专用：清空（单测互不污染）。 */
    fun clearForTest() = store.clear()
}

/** [transformPartsCached] 的产物：换肤后的 parts + 本次现算出的条目（落盘记账用）。 */
internal class CachedSkinParts(val parts: List<ChatMessagePart>, val fresh: List<FreshSkinPart>)

/** 本次现算的未命中条目：[index] 在原 parts 内的下标；[cacheable] 见方案 D4。 */
internal class FreshSkinPart(val index: Int, val part: ChatMessagePart, val cacheable: Boolean)

/**
 * [DisplayRegexTransformer.transformParts] 的缓存版（异步现算路径，`SkinDispatcher` 侧唯一入口）：
 * 空表原列表实例直返（与通道侧守卫同款）；非空逐 part 查 [DisplayRegexPartCache]，未命中才现算
 * （含「无变化保原实例」的恒等条目——后续帧零现算）；**可缓存**才写回（D4）。输出与
 * transformParts 逐字节等价（DisplayRegexPartCacheTest 对拍锁定），差别只在「哪一帧、哪个线程
 * 付现算」与降级产物的缓存资格。[fresh] = 未命中现算的条目集，交 [DisplaySkinHandle.recordSettled]。
 */
internal fun transformPartsCached(
    role: ChatRole,
    parts: List<ChatMessagePart>,
    depth: Int,
    scripts: List<RegexScript>,
    scriptsStamp: String,
    macroStamp: String,
    macroEvaluator: DisplayMacroEvaluator? = null,
): CachedSkinParts {
    if (scripts.isEmpty()) return CachedSkinParts(parts, emptyList())
    val macroEval = macroEvaluator?.let { ev -> { text: String -> ev.eval(text) } }
    val out = ArrayList<ChatMessagePart>(parts.size)
    val fresh = mutableListOf<FreshSkinPart>()
    parts.forEachIndexed { index, part ->
        val key = DisplayRegexPartCache.Key(role, depth, scriptsStamp, macroStamp, part)
        val cached = DisplayRegexPartCache.get(key)
        if (cached != null) {
            out += cached
        } else {
            val computed = DisplayRegexTransformer.transformPartResult(
                role, part, depth, scripts, macroEval = macroEval,
            )
            if (computed.cacheable) DisplayRegexPartCache.put(key, computed.part)
            out += computed.part
            fresh += FreshSkinPart(index, computed.part, computed.cacheable)
        }
    }
    return CachedSkinParts(out, fresh)
}

/**
 * 同步 best-effort 换肤结果：命中 part 已是皮肤实例、未命中 part 仍为原实例（[missing] = 未命中数）。
 */
internal class SkinnedParts(val parts: List<ChatMessagePart>, val missing: Int)

/**
 * 主线程侧的**零正则**缓存查询（异步换肤的首帧初值来源，见 DisplaySkin.kt）：
 * 逐 part 查 [DisplayRegexPartCache]——命中给上帧皮肤，未命中给原 part（**原文先上屏**），
 * 未命中数交调用方决定是否派后台现算。不查脚本路由也不跑正则，故可在组合期直接调用。
 * （提升进缓存的磁盘条目在会话加载同程完成，见 [DisplaySkinSnapshotStore.promote]。）
 */
internal fun skinnedPartsIfCached(
    role: ChatRole,
    parts: List<ChatMessagePart>,
    depth: Int,
    scriptsStamp: String,
    macroStamp: String,
): SkinnedParts {
    var missing = 0
    val out = parts.map { part ->
        DisplayRegexPartCache.get(DisplayRegexPartCache.Key(role, depth, scriptsStamp, macroStamp, part))
            ?: run {
                missing++
                part
            }
    }
    return SkinnedParts(out, missing)
}

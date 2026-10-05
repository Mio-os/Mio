package com.mine.minechat.core.domain.prompt.worldbook

import com.mine.minechat.core.model.WorldInfoPosition

/** 合并策略（对照 worldinfo.py merge 的 strategy 字符串）。 */
enum class MergeStrategy(val stName: String) {
    /** 角色 + 全局混在一起统一排序（ST 默认，源码 [...global, ...character].sort）。 */
    EVENLY("evenly"),

    /** 角色条目全排前面（各自组内排序后拼接）。 */
    CHARACTER_FIRST("character_first"),

    /** 全局条目全排前面。 */
    GLOBAL_FIRST("global_first");

    companion object {
        /** ST 配置字符串 → 枚举；未知名回落 [EVENLY]（Python else 分支同义）。 */
        fun fromStName(name: String?): MergeStrategy =
            entries.firstOrNull { it.stName == name } ?: EVENLY
    }
}

/**
 * 同 order 时的 tie-break（对照 sort_entries 的 tie_break 参数）。
 * ⚠ Python 代码只有 `'array_reverse'` 一个特判（tie=-idx），**其余任何字符串**（含配置里的
 * 'uid_desc'/'uid_asc'）都走 tie=+idx——名字有误导，代码为准（9/9 逐字节验证跑的就是 'uid_desc'）。
 */
enum class MergeTieBreak {
    /**
     * tie = -下标：同 order 组内 = 合并数组顺序的逆序。⚠ 这是【早期把 unshift 建模在合并期】的产物，
     * 已被构建期反转（[WorldBookLayout.join] / [WorldBookDepthGrouper]）取代——ST 真实路径 merge 用
     * [NATURAL]，本值仅留给 merger 单元行为测试；与构建期反转叠加会【双重反转】。
     */
    ARRAY_REVERSE,

    /** tie = +下标：同 order 组内保持合并数组原序（'uid_desc' 等一切非 array_reverse 值）。 */
    NATURAL;

    companion object {
        fun fromStName(name: String?): MergeTieBreak =
            if (name == "array_reverse") ARRAY_REVERSE else NATURAL
    }
}

/** applyOverrides 命中记录（uid, 旧 position 码, 新 position 码），对照 Python hit 三元组。 */
data class PositionOverrideHit(val uid: String, val oldPosition: Int, val newPosition: Int)

/**
 * 四路合并 + 排序（对照 worldinfo.py merge / sort_entries / _tag_index / apply_overrides）。
 *
 * 源码真实机制（坑点 1）：ST 的 unshift 反转（`sortFn=(a,b)=>b.order-a.order` 降序稳定排序后逐个
 * unshift，净效果 = order 升序、同 order 组内 = 激活序逆序）复刻在【构建期】——BEFORE/AFTER 见
 * [WorldBookLayout.join]、AT_DEPTH 见 [WorldBookDepthGrouper]。故 merge 应保持 [MergeTieBreak.NATURAL]
 * （配置.py 'uid_desc'）；若 merge 再用 ARRAY_REVERSE 会与构建期反转叠加成【双重反转】。
 * ARRAY_REVERSE 仅留给 merger 单元行为测试。
 *
 * 打标时序（忠实复刻）：evenly = 先 tag(global+character 拼接) 再排（tie 用 _i）；
 * character_first / global_first = 各桶先排（此时未打标 → tie 退回 uid 串）再分别 tag；
 * chat/persona 恒未打标排（tie=uid 串）；最后整体重 tag 成全局下标。
 *
 * 已知偏差（Python 会崩、Kotlin 兜底，golden 避开）：ARRAY_REVERSE 对未打标条目 Python 是
 * `-字符串` TypeError，Kotlin 定义为 uid 串逆序；真实卡 uid 是 int（数值序），MineChat uid
 * 恒为 String（字典序）——golden 两侧同用字符串 uid，逐字节可比。
 */
object WorldBookMerger {

    /**
     * 合并四路：chat + persona 恒在最前（ST 优先级 chatLore > personaLore > 其余），
     * character/global 按 [strategy] 组织；返回前整体重打 `_i` 下标。
     */
    fun merge(
        buckets: WorldBookBuckets,
        strategy: MergeStrategy = MergeStrategy.EVENLY,
        ascending: Boolean = true,
        tieBreak: MergeTieBreak = MergeTieBreak.NATURAL,
    ): List<WorldInfoEntry> {
        val chat = sortEntries(buckets.chat, ascending, tieBreak)
        val persona = sortEntries(buckets.persona, ascending, tieBreak)
        val rest = when (strategy) {
            MergeStrategy.CHARACTER_FIRST ->
                tagIndex(sortEntries(buckets.character, ascending, tieBreak)) +
                    tagIndex(sortEntries(buckets.global, ascending, tieBreak))
            MergeStrategy.GLOBAL_FIRST ->
                tagIndex(sortEntries(buckets.global, ascending, tieBreak)) +
                    tagIndex(sortEntries(buckets.character, ascending, tieBreak))
            MergeStrategy.EVENLY ->
                sortEntries(tagIndex(buckets.global + buckets.character), ascending, tieBreak)
        }
        return tagIndex(chat + persona + rest)
    }

    /**
     * 手动覆盖条目 position（卡导出时 position 可能塌缩成 0，配置 `position_overrides` 修正）。
     * 就地改写 [WorldInfoEntry.position]，返回命中记录（uid 不在 overrides 的条目不动）。
     */
    fun applyOverrides(
        entries: List<WorldInfoEntry>,
        overrides: Map<String, WorldInfoPosition>,
    ): List<PositionOverrideHit> {
        if (overrides.isEmpty()) return emptyList()
        val hits = mutableListOf<PositionOverrideHit>()
        for (e in entries) {
            val p = overrides[e.uid] ?: continue
            hits += PositionOverrideHit(e.uid, e.position.code, p.code)
            e.position = p
        }
        return hits
    }

    /** 对照 sort_entries：主键 order（方向由 [ascending]），次键 ±(_i 或 uid 串)。稳定排序。 */
    private fun sortEntries(
        entries: List<WorldInfoEntry>,
        ascending: Boolean,
        tieBreak: MergeTieBreak,
    ): List<WorldInfoEntry> = entries.sortedWith { a, b ->
        val oa = if (ascending) a.order else -a.order
        val ob = if (ascending) b.order else -b.order
        val byOrder = oa.compareTo(ob)
        if (byOrder != 0) byOrder
        else {
            val reverse = tieBreak == MergeTieBreak.ARRAY_REVERSE
            val byTie = if (a.index >= 0 && b.index >= 0) {
                a.index.compareTo(b.index)
            } else {
                a.uid.compareTo(b.uid)
            }
            if (reverse) -byTie else byTie
        }
    }

    /** 对照 _tag_index：就地记录数组下标（`_i`）并原样返回。 */
    private fun tagIndex(entries: List<WorldInfoEntry>): List<WorldInfoEntry> {
        entries.forEachIndexed { i, e -> e.index = i }
        return entries
    }
}

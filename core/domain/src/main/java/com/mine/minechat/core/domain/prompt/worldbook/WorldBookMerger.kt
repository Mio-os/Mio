package com.mine.minechat.core.domain.prompt.worldbook

import com.mine.minechat.core.model.WorldInfoPosition

// 合并策略（ST strategy 字符串）。
enum class MergeStrategy(val stName: String) {
    // 角色 + 全局混在一起统一排序（ST 默认）。
    EVENLY("evenly"),

    // 角色条目全排前面。
    CHARACTER_FIRST("character_first"),

    // 全局条目全排前面。
    GLOBAL_FIRST("global_first");

    companion object {
        // ST 配置字符串 → 枚举；未知名回落 EVENLY。
        fun fromStName(name: String?): MergeStrategy =
            entries.firstOrNull { it.stName == name } ?: EVENLY
    }
}

// 同 order 时的 tie-break：仅 'array_reverse' 特判为逆序，其余任何值都走自然序。
enum class MergeTieBreak {
    // 同 order 组内逆序；仅留给单元测试，正常路径须用 NATURAL（避免双重反转）。
    ARRAY_REVERSE,

    // 同 order 组内保持合并数组原序。
    NATURAL;

    companion object {
        fun fromStName(name: String?): MergeTieBreak =
            if (name == "array_reverse") ARRAY_REVERSE else NATURAL
    }
}

// applyOverrides 命中记录（uid, 旧 position 码, 新 position 码）。
data class PositionOverrideHit(val uid: String, val oldPosition: Int, val newPosition: Int)

// 四路合并 + 排序：chat/persona 恒在最前，character/global 按策略组织，返回前整体重打 _i 下标。
// unshift 反转已建在构建期（join / DepthGrouper），merge 须保持 NATURAL。
object WorldBookMerger {

    // 合并四路并整体重打 _i 下标。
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

    // 手动覆盖条目 position（卡导出塌缩时由配置修正），返回命中记录；未命中条目不动。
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

    // 主键 order（方向由 ascending），次键 ±(_i 或 uid 串)，稳定排序。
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

    // 就地记录数组下标 _i 并原样返回。
    private fun tagIndex(entries: List<WorldInfoEntry>): List<WorldInfoEntry> {
        entries.forEachIndexed { i, e -> e.index = i }
        return entries
    }
}

package com.mine.minechat.core.domain.prompt.worldbook

import com.mine.minechat.core.model.WorldBookEntry
import com.mine.minechat.core.model.WorldInfoPosition

/**
 * 四路收集来源（对照 worldinfo.py collect 的 buckets；ST 优先级 chatLore > personaLore >
 * (characterLore / globalLore)，优先级体现在合并顺序，见 [WorldBookMerger]）。
 *
 * MineChat 落位（方案.md §3.6）：卡内嵌书与助手私有书都存 `world_books(owner=助手)` → [CHARACTER]；
 * 连接表引用的全局书 → [GLOBAL]；[CHAT]/[PERSONA] 预留（暂无聊天级书与人格系统）。
 */
enum class WorldBookSource { CHARACTER, GLOBAL, CHAT, PERSONA }

/**
 * 世界书工作条目 —— [WorldBookEntry] 进组装管线后的归一形态
 * （对照 worldinfo.py norm_card_entry / norm_lorebook_entry 的输出 dict）。
 *
 * var 字段即 Python 侧被就地改写的键：[position]（applyOverrides 覆盖）、[content]
 * （阶段 F 过宏 + WORLD_INFO 正则）、[index]（合并时打 `_i` 原始下标标签，排序 tie-break 用，
 * 方案.md 坑点 1）。激活判读字段（keys/constant/selectiveLogic…）全程只读。
 *
 * 注意：激活扫描**不读** [selective] 开关——Python activate 只看 keysecondary 是否非空
 * （selective=false 但副关键词非空时逻辑判定照样生效，忠实保留的 ST 怪癖）。
 */
class WorldInfoEntry(
    /** 条目 id（ST uid），全库唯一（Room 主键）。 */
    val uid: String,
    val source: WorldBookSource,
    val title: String = "",
    val keys: List<String> = emptyList(),
    val keysecondary: List<String> = emptyList(),
    val constant: Boolean = false,
    val selective: Boolean = false,
    /** 0=AND_ANY 1=NOT_ALL 2=NOT_ANY 3=AND_ALL（对照 worldinfo.py LOGIC）。 */
    val selectiveLogic: Int = 0,
    val enabled: Boolean = true,
    /** ST insertion_order / order（排序键）。 */
    val order: Int = 100,
    var position: WorldInfoPosition = WorldInfoPosition.AFTER,
    val depth: Int = 4,
    /** 深度注入角色：0=system 1=user 2=assistant。 */
    val role: Int = 0,
    val probability: Int = 100,
    val useProbability: Boolean = false,
    /** 大小写敏感（ST matchKeys #transformString：false → 干草与 key 双侧 lowercase 再比对）。 */
    val caseSensitive: Boolean = false,
    /** 整词匹配（ST matchKeys：单词 key 走 `(?:^|\W)…(?:$|\W)` 边界，多词 key 退化为子串）。 */
    val matchWholeWords: Boolean = false,
    var content: String = "",
    /** `_i`：合并数组中的原始下标；-1 = 未打标（排序 tie-break 退回 uid 串比较）。 */
    var index: Int = -1,
) {
    companion object {
        /** 领域模型 → 工作条目（字段一一映射；id 归 uid、sortOrder 归 order）。 */
        fun from(entry: WorldBookEntry, source: WorldBookSource): WorldInfoEntry = WorldInfoEntry(
            uid = entry.entryId, source = source, title = entry.title,
            keys = entry.keys, keysecondary = entry.keysecondary,
            constant = entry.constant, selective = entry.selective,
            selectiveLogic = entry.selectiveLogic, enabled = entry.enabled,
            order = entry.sortOrder, position = entry.position,
            depth = entry.depth, role = entry.role,
            probability = entry.probability, useProbability = entry.useProbability,
            caseSensitive = entry.caseSensitive, matchWholeWords = entry.matchWholeWords,
            content = entry.content,
        )
    }
}

/**
 * 四路分桶收集结果（对照 collect 返回的 (buckets, stats)）。
 * [stats] 只含非空桶（Python buckets dict 只为配置了的来源建键）。
 */
data class WorldBookBuckets(
    val character: List<WorldInfoEntry> = emptyList(),
    val global: List<WorldInfoEntry> = emptyList(),
    val chat: List<WorldInfoEntry> = emptyList(),
    val persona: List<WorldInfoEntry> = emptyList(),
) {
    val stats: Map<WorldBookSource, Int>
        get() = buildMap {
            if (character.isNotEmpty()) put(WorldBookSource.CHARACTER, character.size)
            if (global.isNotEmpty()) put(WorldBookSource.GLOBAL, global.size)
            if (chat.isNotEmpty()) put(WorldBookSource.CHAT, chat.size)
            if (persona.isNotEmpty()) put(WorldBookSource.PERSONA, persona.size)
        }
}

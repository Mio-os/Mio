package com.mine.minechat.core.domain.prompt.worldbook

import com.mine.minechat.core.model.WorldBookEntry
import com.mine.minechat.core.model.WorldInfoPosition

// 四路收集来源：卡内嵌书/助手私有书 → CHARACTER，连接表引用的全局书 → GLOBAL，CHAT/PERSONA 预留。
// 优先级 chat > persona > character/global，体现在合并顺序。
enum class WorldBookSource { CHARACTER, GLOBAL, CHAT, PERSONA }

// 世界书工作条目：[WorldBookEntry] 进组装管线后的归一形态，var 字段会被管线就地改写。
// 激活扫描不读 [selective] 开关，只看副关键词是否非空（保留 ST 怪癖）。
class WorldInfoEntry(
    // 条目 id（ST uid），全库唯一。
    val uid: String,
    val source: WorldBookSource,
    val title: String = "",
    val keys: List<String> = emptyList(),
    val keysecondary: List<String> = emptyList(),
    val constant: Boolean = false,
    val selective: Boolean = false,
    // 0=AND_ANY 1=NOT_ALL 2=NOT_ANY 3=AND_ALL。
    val selectiveLogic: Int = 0,
    val enabled: Boolean = true,
    // ST insertion_order（排序键）。
    val order: Int = 100,
    var position: WorldInfoPosition = WorldInfoPosition.AFTER,
    val depth: Int = 4,
    // 深度注入角色：0=system 1=user 2=assistant。
    val role: Int = 0,
    val probability: Int = 100,
    val useProbability: Boolean = false,
    // 大小写敏感。
    val caseSensitive: Boolean = false,
    // 整词匹配。
    val matchWholeWords: Boolean = false,
    var content: String = "",
    // _i 合并下标；-1 = 未打标（tie-break 退回 uid 串比较）。
    var index: Int = -1,
) {
    companion object {
        // 领域模型 → 工作条目（id 归 uid、sortOrder 归 order）。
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

// 四路分桶收集结果；[stats] 只含非空桶。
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

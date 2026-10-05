package com.mine.minechat.core.domain.prompt.card

import com.mine.minechat.core.model.RegexScript
import com.mine.minechat.core.model.WorldBookEntry

/**
 * 解析后的角色卡字段（SillyTavern V2/V3 → MineChat 助手角色卡映射结果）。
 * 对齐 MR `CharacterCardFields`；[name] 即助手名（同源），导入时由调用方写进 Assistant.name。
 * 字段取值规则见 [CharacterCardJsonParser.mapFields]（data 优先、tags/creator/name/source 根回落）。
 */
data class CharacterCardFields(
    val name: String,
    val description: String = "",
    val personality: String = "",
    val scenario: String = "",
    val firstMessage: String = "",
    val mesExamples: String = "",
    val systemPrompt: String = "",
    val postHistoryInstructions: String = "",
    val creatorNotes: String = "",
    val alternateGreetings: List<String> = emptyList(),
    val groupOnlyGreetings: List<String> = emptyList(),
    val nickname: String = "",
    val tags: List<String> = emptyList(),
    val creator: String = "",
    val characterVersion: String = "",
    val source: String = "",
)

/**
 * 卡内嵌世界书（`data.character_book`）的导入视图。
 * 条目已按 worldinfo.py `norm_card_entry` 归一（含 `card_entry_position` 怪癖）；
 * 书 id 由落库方生成（VM 侧 UUID + ownerAssistantId），书名见 [name]（管线不读书名，纯存储展示）。
 */
data class ImportedBook(
    val name: String,
    val entries: List<WorldBookEntry>,
)

/**
 * [CharacterCardJsonParser.parse] 的完整产物：16 字段 + 内嵌资产（阶段 G，方案.md §7）。
 * V1 裸卡（无 data 节点）经 to_v3 归一后**不携带**内嵌书/正则（根级 character_book /
 * extensions.regex_scripts 随归一丢弃，忠实 loader.py `to_v3` 边界）。
 */
data class ParsedCharacterCard(
    val fields: CharacterCardFields,
    val book: ImportedBook?,
    val regexScripts: List<RegexScript>,
)

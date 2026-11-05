package com.mine.minechat.core.domain.prompt.card

import com.mine.minechat.core.model.RegexScript
import com.mine.minechat.core.model.WorldBookEntry

// 解析后的角色卡字段（SillyTavern V2/V3 → MineChat 助手映射结果）；[name] 即助手名。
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

// 卡内嵌世界书（data.character_book）的导入视图；条目已按 worldinfo.py 归一，书 id 由落库方生成。
data class ImportedBook(
    val name: String,
    val entries: List<WorldBookEntry>,
)

// [CharacterCardJsonParser.parse] 的完整产物：16 字段 + 内嵌资产；V1 裸卡经 to_v3 归一后不携带内嵌书/正则。
data class ParsedCharacterCard(
    val fields: CharacterCardFields,
    val book: ImportedBook?,
    val regexScripts: List<RegexScript>,
)

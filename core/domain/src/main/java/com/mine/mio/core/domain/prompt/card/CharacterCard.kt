package com.mine.mio.core.domain.prompt.card

import com.mine.mio.core.model.RegexScript

// 解析后的角色卡字段（SillyTavern V2/V3 → Mio 助手映射结果）；[name] 即助手名。
data class CharacterCardFields(
    val name: String,
    val description: String = "",
    val personality: String = "",
    val scenario: String = "",
    val firstMessage: String = "",
    val mesExamples: String = "",
    val alternateGreetings: List<String> = emptyList(),
)

// [CharacterCardJsonParser.parse] 的完整产物：基础字段 + 内嵌显示正则；V1 裸卡不携带内嵌正则。
data class ParsedCharacterCard(
    val fields: CharacterCardFields,
    val regexScripts: List<RegexScript>,
)

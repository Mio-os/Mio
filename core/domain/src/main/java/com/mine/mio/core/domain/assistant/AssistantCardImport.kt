package com.mine.mio.core.domain.assistant

import com.mine.mio.core.domain.prompt.card.AssistantCardMapper
import com.mine.mio.core.domain.prompt.card.ParsedCharacterCard
import com.mine.mio.core.domain.repository.AssistantRepository
import com.mine.mio.core.domain.repository.RegexRepository
import java.util.UUID

// 导入角色卡：落助手 + 内嵌显示正则脚本（id 本机重生成），返回新助手 id 供跳转详情。
class AssistantCardImport(
    private val assistantRepo: AssistantRepository,
    private val regexRepo: RegexRepository,
) {

    suspend fun import(card: ParsedCharacterCard, modelId: String): String {
        val newId = UUID.randomUUID().toString()
        assistantRepo.upsert(AssistantCardMapper.fromCard(card.fields, id = newId, modelId = modelId))
        card.regexScripts.forEach { script ->
            regexRepo.upsert(script.copy(id = UUID.randomUUID().toString(), ownerAssistantId = newId))
        }
        val privateRegexGroups = regexRepo.getPrivateForAssistant(newId).mapNotNull { it.groupId }.distinct()
        if (privateRegexGroups.isNotEmpty()) {
            assistantRepo.updateAssistantConfig(newId) { config ->
                config.copy(regexGroupIds = (config.regexGroupIds + privateRegexGroups).distinct())
            }
        }
        return newId
    }
}

package com.mine.minechat.core.domain.assistant

import com.mine.minechat.core.domain.prompt.card.AssistantCardMapper
import com.mine.minechat.core.domain.prompt.card.ParsedCharacterCard
import com.mine.minechat.core.domain.repository.AssistantRepository
import com.mine.minechat.core.domain.repository.RegexRepository
import com.mine.minechat.core.domain.repository.WorldBookRepository
import com.mine.minechat.core.model.WorldBook
import java.util.UUID

// 导入角色卡：落助手 + 内嵌世界书/正则脚本（id 本机重生成），返回新助手 id 供跳转详情。
class AssistantCardImport(
    private val assistantRepo: AssistantRepository,
    private val worldBookRepo: WorldBookRepository,
    private val regexRepo: RegexRepository,
) {

    suspend fun import(card: ParsedCharacterCard, modelId: String): String {
        val newId = UUID.randomUUID().toString()
        assistantRepo.upsert(AssistantCardMapper.fromCard(card.fields, id = newId, modelId = modelId))
        val book = card.book
        val bookId = UUID.randomUUID().toString()
        if (book != null && book.entries.isNotEmpty()) {
            worldBookRepo.upsert(
                WorldBook(
                    id = bookId,
                    name = book.name,
                    ownerAssistantId = newId,
                    enabled = true,
                    entries = book.entries,
                )
            )
        }
        card.regexScripts.forEach { script ->
            regexRepo.upsert(script.copy(id = UUID.randomUUID().toString(), ownerAssistantId = newId))
        }
        val privateRegexGroups = regexRepo.getPrivateForAssistant(newId).mapNotNull { it.groupId }.distinct()
        val hasBook = book != null && book.entries.isNotEmpty()
        if (hasBook || privateRegexGroups.isNotEmpty()) assistantRepo.updateAssistantConfig(newId) { config ->
            config.copy(
                worldBookGroupIds = if (hasBook) (config.worldBookGroupIds + bookId).distinct()
                    else config.worldBookGroupIds,
                regexGroupIds = (config.regexGroupIds + privateRegexGroups).distinct(),
            )
        }
        return newId
    }
}
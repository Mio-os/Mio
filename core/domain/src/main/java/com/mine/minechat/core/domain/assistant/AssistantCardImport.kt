package com.mine.minechat.core.domain.assistant

import com.mine.minechat.core.domain.prompt.card.AssistantCardMapper
import com.mine.minechat.core.domain.prompt.card.ParsedCharacterCard
import com.mine.minechat.core.domain.repository.AssistantRepository
import com.mine.minechat.core.domain.repository.RegexRepository
import com.mine.minechat.core.domain.repository.WorldBookRepository
import com.mine.minechat.core.model.WorldBook
import java.util.UUID

/**
 * 导卡建助手级联（自 feature:assistant AssistantViewModel 下沉，2026-10-20）：
 * [AssistantCardMapper.fromCard] 落助手（16 字段 + 本机壳 id/[modelId]，avatar/systemPrompt 留空）
 * → 内嵌书**非空才**建该助手私有世界书（enabled=true，受助手总开关管）→ 内嵌正则逐条落为
 * 该助手私有脚本（scope 保持导入产物 SCOPED）。
 * 书/脚本 id **一律本机重生成**（卡内 id 仅书内唯一 / 是 ST 本地 uuid，直用会跨卡撞主键）。
 * 返回新助手 id（调用方跳转详情用）。
 */
class AssistantCardImport(
    private val assistantRepo: AssistantRepository,
    private val worldBookRepo: WorldBookRepository,
    private val regexRepo: RegexRepository,
) {

    suspend fun import(card: ParsedCharacterCard, modelId: String): String {
        val newId = UUID.randomUUID().toString()
        assistantRepo.upsert(AssistantCardMapper.fromCard(card.fields, id = newId, modelId = modelId))
        val book = card.book
        if (book != null && book.entries.isNotEmpty()) {
            worldBookRepo.upsert(
                WorldBook(
                    id = UUID.randomUUID().toString(),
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
        return newId
    }
}

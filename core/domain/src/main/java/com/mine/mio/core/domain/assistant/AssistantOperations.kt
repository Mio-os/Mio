package com.mine.mio.core.domain.assistant

import com.mine.mio.core.domain.ChatSelection
import com.mine.mio.core.domain.prompt.card.AssistantCardMapper
import com.mine.mio.core.domain.prompt.card.ParsedCharacterCard
import com.mine.mio.core.domain.repository.AssistantRepository
import com.mine.mio.core.domain.repository.AutomationRepository
import com.mine.mio.core.domain.repository.MemoryRepository
import com.mine.mio.core.domain.repository.RegexRepository
import com.mine.mio.core.domain.repository.SessionRepository
import com.mine.mio.core.domain.tool.TodoListStore
import java.util.UUID

// 角色卡导入与删除用例收口（同包合并历史小文件）。

// 导入角色卡：落助手 + 内嵌私有显示正则脚本（id 本机重生成），返回新助手 id 供跳转详情。
class AssistantCardImport(
    private val assistantRepo: AssistantRepository,
    private val regexRepo: RegexRepository,
) {

    suspend fun import(card: ParsedCharacterCard): String {
        val newId = UUID.randomUUID().toString()
        assistantRepo.upsert(AssistantCardMapper.fromCard(card.fields, id = newId))
        card.regexScripts.forEach { script ->
            regexRepo.upsert(script.copy(id = UUID.randomUUID().toString(), ownerAssistantId = newId))
        }
        return newId
    }
}

// 删除角色卡：只删助手行与其私有正则（FK 级联）+ 头像，已挂载该角色卡的会话外键自动 SET NULL，绝不删除任何会话与记忆。
class AssistantDeletion(
    private val assistantRepo: AssistantRepository,
    @Suppress("UNUSED_PARAMETER") memoryRepo: MemoryRepository? = null,
    @Suppress("UNUSED_PARAMETER") sessionRepo: SessionRepository? = null,
    @Suppress("UNUSED_PARAMETER") automation: AutomationRepository? = null,
    @Suppress("UNUSED_PARAMETER") todos: TodoListStore? = null,
    private val selection: ChatSelection,
    @Suppress("UNUSED_PARAMETER") withCascadeStopped: suspend (List<String>, suspend () -> Unit) -> Unit = { _, delete -> delete() },
) {

    suspend fun delete(id: String) {
        val fallback = assistantRepo.assistantsNow().firstOrNull { it.id != id }
        assistantRepo.delete(id)
        if (selection.currentAssistantId.value == id) {
            selection.selectAssistant(fallback?.id.orEmpty())
        }
    }
}

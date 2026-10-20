package com.mine.minechat.core.domain.assistant

import com.mine.minechat.core.domain.ChatSelection
import com.mine.minechat.core.domain.repository.AssistantRepository
import com.mine.minechat.core.domain.repository.MemoryRepository
import com.mine.minechat.core.model.MemoryScope
import com.mine.minechat.core.model.log.MineLog

/**
 * 删助手级联（M2-5，自 feature:assistant AssistantViewModel 下沉，2026-10-20）：
 *  - 回落目标在**删除前**直查库真值（[AssistantRepository.assistantsNow]，非 Flow 快照）——
 *    删除后 Room invalidation → Flow 重发射是异步的，删后读列表会撞上仍含已删行的旧值，
 *    竞态选回已删 id = 悬空指针原地复活；
 *  - 删助手 = 仓库层 FK 级联删其全部会话（[AssistantRepository.delete]）；
 *  - 角色记忆域文件清理（runCatching：失败仅记日志**不阻断**删除主链——预览期残留无害）；
 *  - 删的是当前选中 → 完整切换到回落目标（内存 + 落盘 + 新聊天态），指针不悬空（悬空 =
 *    侧边栏兜底头像 + 发送静默吞消息，2026-10-15 根治）。无回落（正常不可达：内置助手不可删）
 *    则留待下次冷启兜底（悬空校验当空重选）。
 */
class AssistantDeletion(
    private val assistantRepo: AssistantRepository,
    private val memoryRepo: MemoryRepository,
    private val selection: ChatSelection,
) {

    suspend fun delete(id: String) {
        val fallback = assistantRepo.assistantsNow().firstOrNull { it.id != id }
        assistantRepo.delete(id)
        runCatching { memoryRepo.deleteScopeFiles(MemoryScope.assistant(id)) }
            .onFailure { MineLog.w("Memory", "删除助手时清理角色记忆失败", it) }
        if (selection.currentAssistantId.value == id) {
            fallback?.let { selection.selectAssistant(it.id) }
        }
    }
}

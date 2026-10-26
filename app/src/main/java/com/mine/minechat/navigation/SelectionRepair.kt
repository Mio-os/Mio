package com.mine.minechat.navigation

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.mine.minechat.core.domain.ChatSelection
import com.mine.minechat.core.domain.repository.AssistantRepository
import com.mine.minechat.core.model.log.MineLog
import org.koin.compose.koinInject

/**
 * 选中态自愈（2026-10-26 事故根治）：`ChatSelection.currentAssistantId` 是**持久化**的选中态，
 * 而助手行会被清库（预览期 destructive migration）/ 删除 / 重建 ⇒ 选中 id 可能指向**不存在的助手**。
 *
 * 后果是连锁的：所有 `effectiveConfig` 派生面都会变成 `null` —— 配置弹窗各块值退回默认、
 * 工具页六个分区（都以 `config ?: return` 开头）**整页空白**、参数页框空。2026-10-26 现场日志：
 * `assistant id='5f42ac97…' list=1 found=false` ⇒ config 恒 null ⇒ 工具页「一个工具都没有」。
 *
 * 本效应在应用根部观察助手清单：选中 id 空或悬空就**重指到第一个助手**（并把选中态落盘）。
 * 只做一次修复动作，不改变正常选中行为。
 */
@Composable
internal fun SelectionRepairEffect() {
    val selection: ChatSelection = koinInject()
    val assistantRepo: AssistantRepository = koinInject()
    val assistants by assistantRepo.assistants.collectAsStateWithLifecycle(
        initialValue = assistantRepo.assistantsSnapshot(),
    )
    LaunchedEffect(assistants) {
        if (assistants.isEmpty()) return@LaunchedEffect
        val id = selection.currentAssistantId.value
        if (assistants.none { it.id == id }) {
            val target = assistants.first().id
            MineLog.w("SelectionRepair", "选中助手 id='$id' 不在库（${assistants.size} 个）⇒ 重指 '$target'")
            selection.selectAssistant(target)
        }
    }
}

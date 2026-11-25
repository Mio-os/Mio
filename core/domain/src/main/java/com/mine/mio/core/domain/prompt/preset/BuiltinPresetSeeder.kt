package com.mine.mio.core.domain.prompt.preset

import com.mine.mio.core.domain.repository.PresetRepository
import com.mine.mio.core.model.BUILTIN_PRESET_ID
import com.mine.mio.core.model.MEMORY_PRESET_ID
import com.mine.mio.core.model.PresetEntry
import com.mine.mio.core.model.TavernPreset
import com.mine.mio.core.model.ZCODE_PRESET_ID

// 内置预设首次播种与已知旧结构对齐；不持续同步用户编辑后的预设。
object BuiltinPresetSeeder {
    suspend fun seed(repository: PresetRepository) {
        val templates = listOf(
            DefaultPresetFactory.createMinimal().copy(id = BUILTIN_PRESET_ID),
            DevPresets.createZcode().copy(id = ZCODE_PRESET_ID),
            MemoryPresets.createConversation().copy(id = MEMORY_PRESET_ID),
        )
        templates.forEach { template ->
            val existing = repository.getById(template.id)
            val updated = existing?.let { alignLegacy(it, template) } ?: template
            if (updated != existing) repository.upsert(updated)
        }
    }

    internal fun alignLegacy(existing: TavernPreset, template: TavernPreset): TavernPreset {
        val specialId = when (existing.id) {
            ZCODE_PRESET_ID -> "codeMain"
            MEMORY_PRESET_ID -> "memoryDiscipline"
            else -> return existing
        }
        val ids = existing.entries.map { it.identifier }.toSet()
        val oldStandardIds = DefaultPresetFactory.STRUCTURAL_MARKERS + "main"
        // 只认旧工厂结构；已对齐或自行重构的布局不在启动时补回条目。
        if (specialId in ids || ids.intersect(DefaultPresetFactory.DEFAULT_ORDER.toSet()) != oldStandardIds ||
            (existing.id == ZCODE_PRESET_ID && "personaAndChar" !in ids)
        ) return existing

        val standard = template.entries.associateBy { it.identifier }
        val special = standard.getValue(specialId)
        val oldMainName = if (existing.id == ZCODE_PRESET_ID) "主提示词" else "记忆整理规范"
        var keepMerged = false
        val entries = existing.entries.flatMap { entry ->
            when {
                entry.identifier == "main" -> listOf(entry.copy(
                    identifier = specialId,
                    name = if (entry.name == oldMainName) special.name else entry.name,
                ))
                existing.id == ZCODE_PRESET_ID && entry.identifier == "personaAndChar" -> {
                    if (entry.isOriginalMerged()) {
                        listOf("personaDescription", "charDescription").map { id ->
                            standard.getValue(id).copy(enabled = entry.enabled, mounted = entry.mounted)
                        }
                    } else {
                        keepMerged = true
                        listOf(entry)
                    }
                }
                else -> listOf(entry)
            }
        }.toMutableList()
        val templateOrder = template.entries.map { it.identifier }
        template.entries.filter { it.identifier in DefaultPresetFactory.DEFAULT_ORDER }.forEach { entry ->
            if (entries.none { it.identifier == entry.identifier }) {
                val following = templateOrder.drop(templateOrder.indexOf(entry.identifier) + 1).toSet()
                val insertAt = entries.indexOfFirst { it.identifier in following }.takeIf { it >= 0 } ?: entries.size
                val added = if (keepMerged && entry.identifier in setOf("personaDescription", "charDescription")) {
                    entry.copy(enabled = false)
                } else entry
                entries.add(insertAt, added)
            }
        }
        return existing.copy(entries = entries.mapIndexed { index, entry -> entry.copy(entryIndex = index) })
    }

    private fun PresetEntry.isOriginalMerged(): Boolean = copy(entryIndex = 0, enabled = true, mounted = true) ==
        PresetEntry(
            entryIndex = 0, identifier = "personaAndChar", name = "用户与角色",
            content = "{{persona}}\n\n{{description}}", systemPrompt = true,
        )
}

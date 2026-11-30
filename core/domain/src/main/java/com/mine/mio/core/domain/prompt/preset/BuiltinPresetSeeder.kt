package com.mine.mio.core.domain.prompt.preset

import com.mine.mio.core.domain.repository.PresetRepository
import com.mine.mio.core.model.BUILTIN_PRESET_ID
import com.mine.mio.core.model.MEMORY_PRESET_ID
import com.mine.mio.core.model.ZCODE_PRESET_ID

// 内置预设首次播种；仅在缺失时写入模板，不覆盖用户已编辑的预设。
object BuiltinPresetSeeder {
    suspend fun seed(repository: PresetRepository) {
        val templates = listOf(
            DefaultPresetFactory.createMinimal().copy(id = BUILTIN_PRESET_ID),
            DevPresets.createZcode().copy(id = ZCODE_PRESET_ID),
            MemoryPresets.createConversation().copy(id = MEMORY_PRESET_ID),
        )
        templates.forEach { template ->
            if (repository.getById(template.id) == null) {
                repository.upsert(template)
            }
        }
    }
}

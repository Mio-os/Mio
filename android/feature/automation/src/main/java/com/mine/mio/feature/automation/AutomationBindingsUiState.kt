package com.mine.mio.feature.automation

import com.mine.mio.core.model.AutomationTask
import com.mine.mio.core.model.KnowledgeBase
import com.mine.mio.core.model.ModelInfo
import com.mine.mio.core.model.RegexGroup
import com.mine.mio.core.model.TavernPreset
import com.mine.mio.core.model.Container

internal data class AutomationBindingsUiState(
    val task: AutomationTask? = null,
    val presets: List<TavernPreset> = emptyList(),
    val groups: AutomationBindingGroups = AutomationBindingGroups(),
    val resources: AutomationBindingResources = AutomationBindingResources(),
    val showLinuxContainer: Boolean = true,
)

internal data class AutomationBindingGroups(
    val regexes: List<RegexGroup> = emptyList(),
)

internal data class AutomationBindingResources(
    val knowledge: List<KnowledgeBase> = emptyList(),
    val advancedProfiles: List<com.mine.mio.core.model.generation.AdvancedImageProfile> = emptyList(),
    val videoProfiles: List<com.mine.mio.core.model.generation.VideoProfile> = emptyList(),
    val images: List<ModelInfo> = emptyList(),
    val workspaces: List<Container> = emptyList(),
    val compressModels: List<ModelInfo> = emptyList(),
)

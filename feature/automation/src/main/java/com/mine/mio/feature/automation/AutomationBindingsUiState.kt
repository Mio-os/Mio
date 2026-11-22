package com.mine.mio.feature.automation

import com.mine.mio.core.model.AutomationTask
import com.mine.mio.core.model.FlowGraph
import com.mine.mio.core.model.KnowledgeBase
import com.mine.mio.core.model.ModelInfo
import com.mine.mio.core.model.RegexGroup
import com.mine.mio.core.model.TavernPreset
import com.mine.mio.core.model.WorkEnv
import com.mine.mio.core.model.WorldBook

internal data class AutomationBindingsUiState(
    val task: AutomationTask? = null,
    val presets: List<TavernPreset> = emptyList(),
    val groups: AutomationBindingGroups = AutomationBindingGroups(),
    val resources: AutomationBindingResources = AutomationBindingResources(),
)

internal data class AutomationBindingGroups(
    val books: List<WorldBook> = emptyList(),
    val regexes: List<RegexGroup> = emptyList(),
)

internal data class AutomationBindingResources(
    val knowledge: List<KnowledgeBase> = emptyList(),
    val advancedProfiles: List<com.mine.mio.core.model.generation.AdvancedImageProfile> = emptyList(),
    val videoProfiles: List<com.mine.mio.core.model.generation.VideoProfile> = emptyList(),
    val images: List<ModelInfo> = emptyList(),
    val workspaces: List<WorkEnv> = emptyList(),
    val compressModels: List<ModelInfo> = emptyList(),
    val flows: List<FlowGraph> = emptyList(),
)

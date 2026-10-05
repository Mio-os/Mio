package com.mine.minechat.feature.tools

import androidx.lifecycle.ViewModel
import com.mine.minechat.core.domain.tool.Tool
import com.mine.minechat.core.domain.tool.ToolCatalog
import com.mine.minechat.core.model.ToolSource

/** 本地工具列表页：按工具组聚合出「工具集」，一行一个（P0 仅「萌娘百科」）。 */
class LocalToolsViewModel(catalog: ToolCatalog) : ViewModel() {
    val toolSets: List<ToolSet> = catalog.all()
        .filter { it.definition.source == ToolSource.LOCAL }
        .groupBy { it.definition.group }
        .map { (group, tools) -> ToolSet(id = group, tools = tools) }
}

/** 一个工具集（= 一个工具组，如「萌娘百科」三子工具）。 */
data class ToolSet(
    val id: String,
    val tools: List<Tool>,
)
package com.mine.minechat.core.domain.tool

import com.mine.minechat.core.model.ToolDefinition
import com.mine.minechat.core.model.ToolSource
import kotlinx.coroutines.currentCoroutineContext
import kotlin.coroutines.AbstractCoroutineContextElement
import kotlin.coroutines.CoroutineContext

class ToolExposureContext(
    val excludedNames: Set<String>,
    val excludedLocalGroups: Set<String> = emptySet(),
) : AbstractCoroutineContextElement(Key) {
    companion object Key : CoroutineContext.Key<ToolExposureContext>
}

suspend fun ToolDefinition.isExcluded(): Boolean {
    val exposure = currentCoroutineContext()[ToolExposureContext] ?: return false
    return name in exposure.excludedNames || (source == ToolSource.LOCAL && group in exposure.excludedLocalGroups)
}

fun List<String>.withToolGroup(group: String, enabled: Boolean): List<String> =
    if (enabled) (this + group).distinct() else (this - group).distinct()

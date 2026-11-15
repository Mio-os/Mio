package com.mine.minechat.core.agent.orchestrate

import com.mine.minechat.core.domain.automation.BeforeRunKnowledge
import com.mine.minechat.core.domain.tool.TurnIdentity

// One context per Run. A later tool round can reuse the first result, never start a new lookup.
internal class RunKnowledgeContext(
    private val action: BeforeRunKnowledge,
    private val identity: TurnIdentity,
) {
    private var firstAssembly = true
    private var knowledge: Pair<String, String>? = null

    fun forAssembly(assistantId: String, modelId: String): suspend (String, String) -> String {
        val first = firstAssembly
        firstAssembly = false
        return { library, input ->
            if (first && knowledge == null) {
                knowledge = library to action.retrieve(identity, assistantId, library, modelId, input)
            }
            knowledge?.takeIf { it.first == library }?.second.orEmpty()
        }
    }
}

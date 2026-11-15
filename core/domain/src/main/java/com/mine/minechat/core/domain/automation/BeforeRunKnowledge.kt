package com.mine.minechat.core.domain.automation

import com.mine.minechat.core.domain.tool.TurnIdentity

fun interface BeforeRunKnowledge {
    suspend fun retrieve(
        identity: TurnIdentity,
        assistantId: String,
        knowledgeBaseId: String,
        sessionModelId: String,
        input: String,
    ): String
}

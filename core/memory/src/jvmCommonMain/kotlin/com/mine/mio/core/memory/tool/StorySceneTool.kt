package com.mine.mio.core.memory.tool

import com.mine.mio.core.domain.automation.actionFor
import com.mine.mio.core.domain.prompt.memory.StorySceneMemory
import com.mine.mio.core.domain.repository.AutomationRepository
import com.mine.mio.core.domain.repository.SessionRepository
import com.mine.mio.core.domain.tool.MEMORY_TOOL_ID
import com.mine.mio.core.domain.tool.Tool
import com.mine.mio.core.domain.tool.ToolCallContext
import com.mine.mio.core.model.AutomationAction
import com.mine.mio.core.model.RunSource
import com.mine.mio.core.model.SessionType
import com.mine.mio.core.model.ToolDefinition
import com.mine.mio.core.model.ToolResultContent
import com.mine.mio.core.model.ToolSource
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject

internal class StorySceneTool(
    private val sessions: SessionRepository,
    private val automation: AutomationRepository,
) : Tool {
    override val definition = ToolDefinition(
        name = StorySceneMemory.TOOL,
        description = "登记本轮已写完的一场小说正文。每场一次。提交事件、正文中逐字出现的短证据、人物状态变化。讨论、提纲与假设不登记。",
        inputSchema = Json.decodeFromString<JsonObject>(
            """{
                "type":"object", "required":["event","evidence","changes"],
                "properties":{
                    "event":{"type":"string","description":"时间、地点、参与者、已发生的事及其影响"},
                    "evidence":{"type":"string","description":"本轮已写正文中的一段逐字引文"},
                    "changes":{"type":"array","items":{
                        "type":"object","required":["subject","field","value"],
                        "properties":{
                            "subject":{"type":"string","description":"固定的人物名或关系名"},
                            "field":{"type":"string","description":"地点、伤势、目标、持有、弧光、已知信息或关系等稳定字段"},
                            "value":{"type":"string","description":"本场结束后的值"}
                        }
                    }}
                }
            }""",
        ),
        source = ToolSource.LOCAL,
        group = MEMORY_TOOL_ID,
        access = com.mine.mio.core.model.ToolAccess.WRITE,
        hiddenFromModelCatalog = true,
    )

    override suspend fun invoke(arguments: JsonObject, call: ToolCallContext): ToolResultContent {
        val session = sessions.getById(call.sessionId)
        if (call.runSource != RunSource.USER || call.replyId.isNullOrBlank() || session?.sessionType != SessionType.MAIN ||
            (call.rootSessionId != null && call.rootSessionId != session.id) ||
            automation.actionFor(AutomationAction.STORY_SCENE, session.id, session.assistantId, session.config?.presetId.orEmpty()) == null
        ) return ToolResultContent("当前回复未启用小说场景记忆。", isError = true)
        if (StorySceneMemory.decode(arguments.toString()) == null) {
            return ToolResultContent("请填写事件、正文原句和有效的状态变化。", isError = true)
        }
        return ToolResultContent(StorySceneMemory.RECEIPT)
    }
}

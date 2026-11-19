package com.mine.minechat.core.domain.session

import com.mine.minechat.core.model.*
import com.mine.minechat.core.model.generation.*
import kotlinx.serialization.json.*
import org.junit.jupiter.api.*
import org.junit.jupiter.api.Assertions.*

class VideoBindingTest {
    @TestFactory fun independentBindings() = listOf(null, "", "same", "other").flatMap { simple ->
        listOf(null, "", "same", "other").map { advanced -> DynamicTest.dynamicTest("simple=$simple advanced=$advanced") {
            val parent = AgentConfigResolver.resolve(AgentConfigResolver.builtin, AgentConfigSource(AgentConfigScope.GLOBAL),
                AgentConfigOverrides(buildJsonObject { put("imageModelId", "legacy"); put("videoProfileId", "profile") }))
            val overrides = AgentConfigOverrides(buildJsonObject {
                if (simple != null) put("imageModelId", if (simple.isEmpty()) JsonNull else JsonPrimitive(simple))
                if (advanced != null) put("videoProfileId", if (advanced.isEmpty()) JsonNull else JsonPrimitive(advanced))
            })
            val resolved = AgentConfigResolver.resolve(parent, AgentConfigSource(AgentConfigScope.ASSISTANT, "assistant"), overrides).values
            assertEquals(simple ?: "legacy", resolved.imageModelId); assertEquals(advanced ?: "profile", resolved.videoProfileId)
            assertEquals(resolved, Json.decodeFromString<SessionConfig>(Json.encodeToString(resolved)))
            val flow = AgentConfigResolver.forFlowNode(resolved, "preset")
            assertEquals(resolved.videoProfileId, flow.videoProfileId); assertEquals(resolved.imageModelId, flow.imageModelId)
        } }
    }
    @Test fun oldSnapshotHasNoAdvancedBinding() {
        val old = Json.decodeFromString<SessionConfig>("""{"imageModelId":"keep"}""")
        assertEquals("", old.videoProfileId); assertEquals("keep", old.imageModelId)
    }
}

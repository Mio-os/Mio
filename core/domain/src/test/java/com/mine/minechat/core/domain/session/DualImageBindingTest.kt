package com.mine.minechat.core.domain.session

import com.mine.minechat.core.model.*
import com.mine.minechat.core.model.generation.*
import kotlinx.serialization.json.*
import org.junit.jupiter.api.*
import org.junit.jupiter.api.Assertions.*

class DualImageBindingTest {
    @TestFactory fun independentBindings() = listOf(null, "", "same", "other").flatMap { simple ->
        listOf(null, "", "same", "other").map { advanced -> DynamicTest.dynamicTest("simple=$simple advanced=$advanced") {
            val parent = AgentConfigResolver.resolve(AgentConfigResolver.builtin, AgentConfigSource(AgentConfigScope.GLOBAL),
                AgentConfigOverrides(buildJsonObject { put("imageModelId", "legacy"); put("advancedImageProfileId", "profile") }))
            val overrides = AgentConfigOverrides(buildJsonObject {
                if (simple != null) put("imageModelId", if (simple.isEmpty()) JsonNull else JsonPrimitive(simple))
                if (advanced != null) put("advancedImageProfileId", if (advanced.isEmpty()) JsonNull else JsonPrimitive(advanced))
            })
            val resolved = AgentConfigResolver.resolve(parent, AgentConfigSource(AgentConfigScope.ASSISTANT, "assistant"), overrides).values
            assertEquals(simple ?: "legacy", resolved.imageModelId); assertEquals(advanced ?: "profile", resolved.advancedImageProfileId)
            assertEquals(resolved, Json.decodeFromString<SessionConfig>(Json.encodeToString(resolved)))
            val flow = AgentConfigResolver.forFlowNode(resolved, "preset")
            assertEquals(resolved.advancedImageProfileId, flow.advancedImageProfileId); assertEquals(resolved.imageModelId, flow.imageModelId)
        } }
    }
    @Test fun oldSnapshotHasNoAdvancedBinding() {
        val old = Json.decodeFromString<SessionConfig>("""{"imageModelId":"keep"}""")
        assertEquals("", old.advancedImageProfileId); assertEquals("keep", old.imageModelId)
    }
    @TestFactory fun ratioRoundTrips() = AdvancedImageProfile.ratios.map { ratio -> DynamicTest.dynamicTest(ratio) {
        val profile = AdvancedImageProfile("id", "重复名字🎨", "https://image.test/v1beta", "model-1.5", ratio)
        assertEquals(profile, Json.decodeFromString<AdvancedImageProfile>(Json.encodeToString(profile)))
    } }
    @TestFactory fun invalidProfileInputs() = listOf("bad/model", "models/test", "../x", "?key", "", "a:b", "a b").map { wire ->
        DynamicTest.dynamicTest("invalid '$wire'") { assertThrows(IllegalArgumentException::class.java) {
            AdvancedImageProfile("id", "配置", "https://image.test/v1beta", wire)
        } }
    }
    @TestFactory fun rejectsNonBaseUrls() = listOf("general-id", "ftp://server", "https://user:pass@image.test",
        "https://image.test/?key=bad", "https://image.test/#bad", "https://image.test:99999", "http:///no-host").map { url ->
        DynamicTest.dynamicTest(url) { assertThrows(IllegalArgumentException::class.java) {
            AdvancedImageProfile("id", "配置", url, "wire")
        } }
    }
}

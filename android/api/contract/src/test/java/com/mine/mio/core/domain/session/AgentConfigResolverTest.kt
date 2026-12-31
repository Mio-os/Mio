package com.mine.mio.core.domain.session

import com.mine.mio.core.model.AgentConfigOverrides
import com.mine.mio.core.model.AgentConfigScope
import com.mine.mio.core.model.AgentConfigSource
import com.mine.mio.core.model.FrozenAgentConfig
import com.mine.mio.core.model.SessionConfig
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse

class AgentConfigResolverTest {
    private val global = AgentConfigSource(AgentConfigScope.GLOBAL)
    private val session = AgentConfigSource(AgentConfigScope.SESSION, "main")
    private val main = SessionConfigOwner("main", "assistant")
    private val fork = SessionConfigOwner("fork", "assistant")
    private val child = SessionConfigOwner("child", "assistant")
    private val grandchild = SessionConfigOwner("grandchild", "assistant")

    @Test
    fun `session inherits live global fields and explicit resets survive serialization`() {
        val defaults = AgentConfigResolver.resolve(
            AgentConfigResolver.builtin, global,
            patch("""{"presetId":"default","localTools":["files"],"chatModelId":"model-a","regexEnabled":true}"""),
        )
        val saved = patch("""{"presetId":null,"localTools":[],"regexEnabled":false}""")
        val reloaded = Json.decodeFromString<AgentConfigOverrides>(Json.encodeToString(saved))
        val resolved = AgentConfigResolver.resolve(defaults, session, reloaded)

        assertEquals(saved, reloaded)
        assertEquals("", resolved.values.presetId)
        assertEquals(emptyList(), resolved.values.localTools)
        assertFalse(resolved.values.regexEnabled)
        assertEquals("model-a", resolved.values.chatModelId)
        assertEquals(session, resolved.sources["presetId"])
        assertEquals(global, resolved.sources["chatModelId"])
        assertEquals(AgentConfigScope.BUILTIN, resolved.sources["containerId"]?.scope)

        val updated = AgentConfigResolver.resolve(
            defaults, global, patch("""{"chatModelId":"model-b","presetId":"other","localTools":["web"]}"""),
        )
        val next = AgentConfigResolver.resolve(updated, session, reloaded)
        assertEquals("model-b", next.values.chatModelId)
        assertEquals("", next.values.presetId)
        assertEquals(emptyList(), next.values.localTools)
        assertFalse(next.values.regexEnabled)
    }

    @Test
    fun `frozen session fixes its baseline and fork descendants capture direct parent effective values`() {
        val original = AgentConfigResolver.resolve(
            AgentConfigResolver.builtin, global, patch("""{"presetId":"original","containerId":"ws"}"""),
        )
        val saved = FrozenAgentConfig(original, patch("""{"presetId":"parent"}"""))
        val reloaded = Json.decodeFromString<FrozenAgentConfig>(Json.encodeToString(saved))
        val globalNow = AgentConfigResolver.resolve(
            original, global, patch("""{"containerId":"another"}"""),
        )
        val parent = AgentConfigResolver.session(main, reloaded)
        val branch = AgentConfigResolver.session(fork, FrozenAgentConfig(parent))
        val childEffective = AgentConfigResolver.session(
            child, FrozenAgentConfig(parent, patch("""{"presetId":"child"}""")),
        )
        val grandchildEffective = AgentConfigResolver.session(grandchild, FrozenAgentConfig(childEffective))

        assertEquals("another", globalNow.values.containerId)
        assertEquals("ws", parent.values.containerId)
        assertEquals(parent, branch)
        assertEquals("parent", branch.values.presetId)
        assertEquals("child", grandchildEffective.values.presetId)
        assertEquals(AgentConfigSource(AgentConfigScope.SESSION, "child"), grandchildEffective.sources["presetId"])
        assertEquals("original", AgentConfigResolver.session(main, reloaded.copy(overrides = AgentConfigOverrides())).values.presetId)
    }

    @Test
    fun `automation uses its declared defaults independently of the destination`() {
        val taskDefaults = AgentConfigResolver.resolve(
            AgentConfigResolver.builtin, global, patch("""{"chatModelId":"task-model"}"""),
        )
        val target = FrozenAgentConfig(AgentConfigResolver.builtin, patch("""{"chatModelId":"target-model"}"""))
        val task = AgentConfigResolver.automation(taskDefaults, "task", patch("""{"presetId":"task-preset"}"""))
        assertEquals("task-model", task.values.chatModelId)
        assertEquals("task-preset", task.values.presetId)
        assertEquals(AgentConfigSource(AgentConfigScope.AUTOMATION, "task"), task.sources["presetId"])
        assertEquals("target-model", AgentConfigResolver.session(main, target).values.chatModelId)
    }

    @Test
    fun `委托配置保留当前会话预设并支持模型覆盖`() {
        val session = SessionConfig(presetId = "session-preset", chatModelId = "m1")
        assertEquals("session-preset", AgentConfigResolver.forDelegation(session).presetId)
        assertEquals("m2", AgentConfigResolver.forDelegation(session, "m2").chatModelId)
    }

    private fun patch(json: String) = AgentConfigOverrides(Json.parseToJsonElement(json).jsonObject)
}

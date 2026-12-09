package com.mine.mio.core.repository

import com.mine.mio.core.domain.session.AgentConfigResolver
import com.mine.mio.core.model.AgentConfigScope
import com.mine.mio.core.model.AgentConfigSource
import com.mine.mio.core.model.ChatSession
import com.mine.mio.core.model.ConfigScope
import com.mine.mio.core.model.SessionConfig
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

// session.config 配置往返保真与二层实时继承契约：
// 映射不漏（键值不丢不串）、旧快照含退役键可平滑忽略、实时会话只写差分覆盖并在回归全局值时自动清键。
class SessionConfigRoundTripTest {

    @Test
    fun `旧配置快照包含已退役字段时可平滑解码`() {
        val base = AgentConfigResolver.builtin.copy(values = SessionConfig(chatModelId = "m1"))
        val origin = AgentConfigSource(AgentConfigScope.GLOBAL, "")
        val row = configRow(ConfigScope.SESSION, "s").freeze(base, origin, 1)
        val legacy = row.copy(
            baselineJson = row.baselineJson!!.replaceFirst("{", """{"runMode":"FLOW","flowId":"legacy-flow","runInterventions":[{"phase":"BEFORE_MAIN","steps":[]}],"""),
            overridesJson = """{"runInterventions":[],"runMode":"FLOW","flowId":"x","chatModelId":"m2"}""",
        )
        assertEquals("m2", legacy.frozenSession().values.chatModelId)
    }

    @Test
    fun `整包真值往返不丢不串`() {
        val base = AgentConfigResolver.builtin.copy(values = fullConfig())
        val origin = AgentConfigSource(AgentConfigScope.GLOBAL, "")
        val c = configRow(ConfigScope.SESSION, "s1").freeze(base, origin, 10).frozenSession().values
        assertEquals(listOf("moegirl", "workenv"), c.localTools)
        assertEquals("p1", c.presetId)
        assertEquals(false, c.regexEnabled)
        assertEquals(listOf("r1"), c.regexGroupIds)
        assertEquals("cm1", c.compressModelId)
        assertEquals(75, c.compressTriggerPercent)
        assertEquals(40, c.compressKeepPercent)
        assertEquals(20, c.compressRatio)
        assertEquals("kb1", c.knowledgeBaseId)
        assertEquals("we1", c.workenvId)
        assertEquals("im1", c.imageModelId)
        assertEquals(listOf("p1:pre", "p2:post"), c.enabledHooks)
    }

    // 同批列防串位：config 在场不挤错 model_id / parent_session_id / 出生锚
    @Test
    fun `同批列一并往返`() {
        val back = session(config = fullConfig()).toEntity().toDomain(config = fullConfig())
        assertEquals("m1", back.modelId)
        assertEquals(null, back.parentSessionId)
        assertEquals("a1", back.assistantId)
    }

    @Test
    fun `sparse overrides preserve frozen baseline and distinguish inherit and clear`() {
        val builtin = AgentConfigResolver.builtin
        val scope = ConfigScope.SESSION
        val origin = AgentConfigSource(AgentConfigScope.GLOBAL, "")
        val base = builtin.copy(values = fullConfig().copy(regexGroupIds = listOf("r1", "r2")))
        val row = configRow(scope, "s1").freeze(base, origin, 10)
        val next = base.values.copy(
            presetId = "", regexEnabled = true, regexGroupIds = emptyList(), workspaceCwd = "/workspace/new",
        )
        val changed = row.patch(base.values, next)
        assertEquals(row.baselineJson, changed.baselineJson)
        assertEquals(row.baselineSourceJson, changed.baselineSourceJson)
        assertEquals("""{"presetId":null,"regexEnabled":true,"regexGroupIds":[]}""",
            changed.overridesJson)
        assertEquals(next.copy(workspaceCwd = ""), changed.frozenSession().values)
        assertEquals("", changed.frozenSession().values.presetId)
        assertEquals("p1", changed.copy(overridesJson = "{}").frozenSession().values.presetId)
    }

    @Test
    fun `automation binding can explicitly mask future defaults and resume inheritance`() {
        val defaults = AgentConfigResolver.builtin
        val row = configRow(ConfigScope.AUTOMATION, "task")
        val key = SessionConfig::workenvId.name
        val cleared = row.patchField(key, defaults.values)
        val groupKey = SessionConfig::regexGroupIds.name
        val disabledGroups = cleared.patchField(groupKey, defaults.values)
        val changed = defaults.copy(values = defaults.values.copy(workenvId = "workspace", regexGroupIds = listOf("one", "two")))

        assertEquals("", disabledGroups.resolve(changed).values.workenvId)
        assertEquals(emptyList<String>(), disabledGroups.resolve(changed).values.regexGroupIds)
        assertEquals("workspace", disabledGroups.patchField(key, null).resolve(changed).values.workenvId)
        assertEquals(listOf("one", "two"), disabledGroups.patchField(groupKey, null).resolve(changed).values.regexGroupIds)
    }

    @Test
    fun `清空两层配置资源绑定保留显式空值且实时会话回归全局时清键`() {
        val defaults = AgentConfigResolver.builtin
        val bound = fullConfig()
        val cleared = bound.copy(
            presetId = "", regexGroupIds = emptyList(),
            imageModelId = "", compressModelId = "", knowledgeBaseId = "", workenvId = "",
            enabledHooks = emptyList(),
        )
        val global = configRow(ConfigScope.GLOBAL, "").patch(defaults.values, bound).patch(bound, cleared)
        val inherited = defaults.copy(values = bound)
        val liveSession = configRow(ConfigScope.SESSION, "s1").patchAgainst(bound, bound, cleared)
        val frozenSession = configRow(ConfigScope.SESSION, "s2")
            .freeze(inherited, AgentConfigSource(AgentConfigScope.AUTOMATION, "t1"), 10)
            .patch(bound, cleared)

        assertEquals(cleared, global.resolve(defaults).values)
        assertEquals(cleared, liveSession.resolveSession(inherited).values)
        assertEquals(cleared, liveSession.resolveSession(inherited.copy(values = bound.copy(workenvId = "new-workspace"))).values)
        assertEquals(cleared, frozenSession.frozenSession().values)

        // 把会话字段改回与全局相等后，覆盖键自动消除
        val restored = liveSession.patchAgainst(bound, cleared, bound)
        assertEquals("{}", restored.overridesJson)
    }

    private fun fullConfig() = SessionConfig(
        chatModelId = "m1",
        localTools = listOf("moegirl", "workenv"),
        presetId = "p1",
        regexEnabled = false,
        regexGroupIds = listOf("r1"),
        compressModelId = "cm1",
        compressTriggerPercent = 75,
        compressKeepPercent = 40,
        compressRatio = 20,
        knowledgeBaseId = "kb1",
        workenvId = "we1",
        imageModelId = "im1",
        enabledHooks = listOf("p1:pre", "p2:post"),
    )

    private fun session(config: SessionConfig?) = ChatSession(
        id = "s1",
        title = "会话甲",
        assistantId = "a1",
        modelId = "m1",
        config = config,
    )
}

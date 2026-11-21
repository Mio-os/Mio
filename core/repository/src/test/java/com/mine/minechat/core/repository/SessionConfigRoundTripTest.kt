package com.mine.minechat.core.repository

import com.mine.minechat.core.domain.session.AgentConfigResolver
import com.mine.minechat.core.model.AgentConfigScope
import com.mine.minechat.core.model.AgentConfigSource
import com.mine.minechat.core.model.Assistant
import com.mine.minechat.core.model.ChatSession
import com.mine.minechat.core.model.ConfigScope
import com.mine.minechat.core.model.InterventionStep
import com.mine.minechat.core.model.RunIntervention
import com.mine.minechat.core.model.RunPhase
import com.mine.minechat.core.model.RunMode
import com.mine.minechat.core.model.SessionConfig
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Test

// session.config 快照列往返保真 + 创建定型契约：
// 映射不漏（键值不丢不串）、SessionConfig.of 全键拷入定型；null 原样往返、坏 JSON 回退 null
class SessionConfigRoundTripTest {

    @Test
    fun `逐条删除后会话保留空步骤`() {
        val before = RunIntervention(RunPhase.BEFORE_MAIN, steps = listOf(InterventionStep("before")))
        val after = RunIntervention(RunPhase.BEFORE_COMMIT, steps = listOf(InterventionStep("after")))
        val base = AgentConfigResolver.builtin.copy(values = SessionConfig(runInterventions = listOf(before, after)))
        val origin = AgentConfigSource(AgentConfigScope.ASSISTANT, "a")
        val row = configRow(ConfigScope.SESSION, "s").freeze(base, origin, 1)
        val initial = row.toSessionConfig()

        val remaining = row.patch(initial, initial.copy(runInterventions = listOf(after)))
        val oneStep = remaining.toSessionConfig()
        assertEquals(listOf(after), oneStep.runInterventions)

        val empty = remaining.patch(oneStep, oneStep.copy(runInterventions = emptyList()))
        val reloaded = empty.toSessionConfig()
        assertEquals(emptyList<RunIntervention>(), reloaded.runInterventions)
        assertEquals(reloaded.copy(chatModelId = "m2"), empty.patch(reloaded, reloaded.copy(chatModelId = "m2")).toSessionConfig())
        assertEquals(emptyList<RunIntervention>(), AgentConfigResolver.forDelegation(base.values).runInterventions)
    }

    @Test
    fun `整包真值往返不丢不串`() {
        val base = com.mine.minechat.core.domain.session.AgentConfigResolver.builtin.copy(values = fullConfig())
        val origin = com.mine.minechat.core.model.AgentConfigSource(com.mine.minechat.core.model.AgentConfigScope.ASSISTANT, "a1")
        val c = configRow(com.mine.minechat.core.model.ConfigScope.SESSION, "s1").freeze(base, origin, 10).toSessionConfig()
        assertEquals(listOf("moegirl", "workenv"), c.localTools)
        assertEquals("p1", c.presetId)
        assertEquals(false, c.worldBookEnabled)
        assertEquals(listOf("w1", "w2"), c.worldBookGroupIds)
        assertEquals(false, c.regexEnabled)
        assertEquals(listOf("r1"), c.regexGroupIds)
        assertEquals("cm1", c.compressModelId)
        assertEquals(75, c.compressTriggerPercent)
        assertEquals(40, c.compressKeepPercent)
        assertEquals(20, c.compressRatio)
        assertEquals("kb1", c.knowledgeBaseId)
        assertEquals("we1", c.workenvId)
        assertEquals("im1", c.imageModelId)
        assertEquals(RunMode.FLOW, c.runMode, "#65：执行模式必须进快照列")
        assertEquals("flow1", c.flowId, "#65：流程图软引用必须进快照列")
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
        val builtin = com.mine.minechat.core.domain.session.AgentConfigResolver.builtin
        val scope = com.mine.minechat.core.model.ConfigScope.SESSION
        val origin = com.mine.minechat.core.model.AgentConfigSource(com.mine.minechat.core.model.AgentConfigScope.ASSISTANT, "a1")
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
        assertEquals(next.copy(workspaceCwd = "/workspace"), changed.frozenSession().values)
        assertEquals("", changed.frozenSession().values.presetId)
        assertEquals("p1", changed.copy(overridesJson = "{}").frozenSession().values.presetId)
    }

    @Test
    fun `automation binding can explicitly mask future defaults and resume inheritance`() {
        val defaults = com.mine.minechat.core.domain.session.AgentConfigResolver.builtin
        val row = configRow(com.mine.minechat.core.model.ConfigScope.AUTOMATION, "task")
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
    fun `清空三个配置层的资源绑定会保留显式空值`() {
        val defaults = AgentConfigResolver.builtin
        val bound = fullConfig()
        val cleared = bound.copy(
            presetId = "", worldBookGroupIds = emptyList(), regexGroupIds = emptyList(),
            imageModelId = "", compressModelId = "", flowId = "", knowledgeBaseId = "", workenvId = "",
        )
        val global = configRow(ConfigScope.GLOBAL, "").patch(defaults.values, bound).patch(bound, cleared)
        val inherited = defaults.copy(values = bound)
        val assistant = configRow(ConfigScope.ASSISTANT, "a1").patch(bound, cleared)
        val session = configRow(ConfigScope.SESSION, "s1")
            .freeze(inherited, AgentConfigSource(AgentConfigScope.ASSISTANT, "a1"), 10)
            .patch(bound, cleared)

        assertEquals(cleared, global.resolve(defaults).values)
        assertEquals(cleared, assistant.resolve(inherited).values)
        assertEquals(cleared, assistant.resolve(inherited.copy(values = bound.copy(workenvId = "new-workspace"))).values)
        assertEquals(cleared, session.toSessionConfig())
    }

    // ---- 创建定型（SessionConfig.of） ----

    @Test
    fun `of 把助手配置全键拷入定型`() {
        val config = SessionConfig.of(fullAssistant())
        assertEquals(listOf("moegirl"), config.localTools)
        assertEquals("p1", config.presetId)
        assertEquals(false, config.worldBookEnabled)
        assertEquals(listOf("w1"), config.worldBookGroupIds)
        assertEquals(false, config.regexEnabled)
        assertEquals(listOf("r1"), config.regexGroupIds)
        assertEquals("cm1", config.compressModelId)
        assertEquals(75, config.compressTriggerPercent)
        assertEquals(40, config.compressKeepPercent)
        assertEquals(20, config.compressRatio)
        assertEquals("kb1", config.knowledgeBaseId)
        assertEquals("we1", config.workenvId)
        assertEquals("im1", config.imageModelId)
        assertEquals(RunMode.FLOW, config.runMode, "of() 漏执行模式 = 快照制被打穿（D5 铁律键）")
        assertEquals("flow1", config.flowId, "of() 漏流程图引用 = 绑定静默丢失")
    }

    // 定型 = 整包拷贝：助手后来的变化与快照无关
    @Test
    fun `定型后助手再改不影响快照`() {
        val config = SessionConfig.of(fullAssistant())
        val mutated = fullAssistant().copy(presetId = "别的")
        val ignored = SessionConfig.of(mutated)
        assertEquals("p1", config.presetId)
        assertEquals("别的", ignored.presetId)
    }

    // ---- 夹具 ----

    private fun fullConfig() = SessionConfig(
        chatModelId = "m1",
        localTools = listOf("moegirl", "workenv"),
        presetId = "p1",
        worldBookEnabled = false,
        worldBookGroupIds = listOf("w1", "w2"),
        regexEnabled = false,
        regexGroupIds = listOf("r1"),
        compressModelId = "cm1",
        compressTriggerPercent = 75,
        compressKeepPercent = 40,
        compressRatio = 20,
        knowledgeBaseId = "kb1",
        workenvId = "we1",
        imageModelId = "im1",
        runMode = RunMode.FLOW,
        flowId = "flow1",
    )

    private fun fullAssistant() = Assistant(
        id = "a1",
        name = "助手甲",
        avatar = "av.png",
        modelId = "m1",
        localTools = listOf("moegirl"),
        presetId = "p1",
        worldBookEnabled = false,
        worldBookGroupIds = listOf("w1"),
        regexEnabled = false,
        regexGroupIds = listOf("r1"),
        compressModelId = "cm1",
        compressTriggerPercent = 75,
        compressKeepPercent = 40,
        compressRatio = 20,
        knowledgeBaseId = "kb1",
        workenvId = "we1",
        imageModelId = "im1",
        runMode = RunMode.FLOW,
        flowId = "flow1",
    )

    private fun session(config: SessionConfig?) = ChatSession(
        id = "s1",
        title = "会话甲",
        assistantId = "a1",
        modelId = "m1",
        config = config,
    )
}

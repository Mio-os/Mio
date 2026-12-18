package com.mine.mio.core.runtime

import com.mine.mio.core.domain.repository.ConfigRepository
import com.mine.mio.core.domain.session.NewChat
import com.mine.mio.core.model.Assistant
import com.mine.mio.core.model.SessionConfig
import com.mine.mio.core.model.WorkspaceConfig
import com.mine.mio.core.model.applySparsePatch
import com.mine.mio.core.model.sanitizeSessionConfigPatch
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Test

/**
 * 真实 `RuntimeSessionSend.create` 三层配置与 4 态脏输入回归单测：
 * 1. 缺省 `workspaceId` 仍继承 `"default"` 工作区默认覆写；
 * 2. 旧版 `encodeDefaults=true` 整包 `workspace` 绝不冲毁全局/工作区 `sandboxMode` / `regexEnabled` / `autoCheckpoints`；
 * 3. 空白 `assistantId` 即使库里存在 `a1` 也绝不偷塞 `a1`；
 * 4. 显式空数组 `[]` / 空串 `""` / `false` 草稿补丁胜过全局与工作区默认；
 * 5. `draftConfig` 含 Class B 凭据键或 `compressRatio: 0` 立即抛出 `IllegalArgumentException`。
 */
class RuntimeSessionSendThreeTierTest {

    private class ThreeTierFakeConfigRepo(initial: SessionConfig) : ConfigRepository {
        private val globalState = MutableStateFlow(initial)
        private val wsOverrides = MutableStateFlow<Map<String, JsonObject>>(emptyMap())

        override fun observeGlobal(): Flow<SessionConfig> = globalState
        override suspend fun global(): SessionConfig = globalState.value
        override suspend fun updateGlobal(transform: (SessionConfig) -> SessionConfig) {
            globalState.value = transform(globalState.value)
        }

        override fun observeWorkspaceConfig(workspaceId: String): Flow<WorkspaceConfig> =
            combine(globalState, wsOverrides) { g, map -> compute(g, map, workspaceId) }

        override suspend fun workspaceConfig(workspaceId: String): WorkspaceConfig =
            compute(globalState.value, wsOverrides.value, workspaceId)

        override suspend fun updateWorkspaceConfig(workspaceId: String, patch: JsonObject): WorkspaceConfig {
            val ws = workspaceId.trim()
            val sanitized = sanitizeSessionConfigPatch(patch, allowWorkspaceId = false)
            val merged = wsOverrides.value[ws].orEmpty().toMutableMap()
            for ((k, v) in sanitized) {
                if (v is JsonNull) merged.remove(k) else merged[k] = v
            }
            wsOverrides.value = wsOverrides.value + (ws to JsonObject(merged))
            return workspaceConfig(ws)
        }

        override suspend fun resetWorkspaceConfig(workspaceId: String): WorkspaceConfig {
            wsOverrides.value = wsOverrides.value - workspaceId.trim()
            return workspaceConfig(workspaceId)
        }

        private fun compute(g: SessionConfig, map: Map<String, JsonObject>, wsId: String): WorkspaceConfig {
            val ws = wsId.trim()
            val ov = map[ws] ?: JsonObject(emptyMap())
            val eff = g.applySparsePatch(ov)
            return WorkspaceConfig(effective = if (ws.isEmpty()) eff else eff.copy(workspaceId = ws), overrides = ov)
        }
    }

    @Test
    fun `RuntimeSessionSend 继承default工作区且阻断encodeDefaults冲毁与偷塞a1并拒收脏草稿`() = runTest {
        val f = AgentRuntimeFactoryTest.Fixture(backgroundScope, emptyList())
        f.assistants.rows["a1"] = Assistant("a1", "默认助手", "")
        val configs = ThreeTierFakeConfigRepo(
            SessionConfig(
                localTools = listOf("search"),
                sandboxMode = "strict",
                regexEnabled = false,
                autoCheckpoints = true,
                compressTriggerPercent = 88,
            ),
        )
        configs.updateWorkspaceConfig(
            "default",
            JsonObject(mapOf("localTools" to JsonArray(listOf(JsonPrimitive("workenv"))))),
        )
        val send = RuntimeSessionSend(f.runtime, f.sessions, f.assistants, configs)

        // 1. 缺省 workspaceId 仍继承 default 工作区的 localTools=["workenv"]，且空 assistantId 绝不偷塞 a1
        val omittedWs = send.create(NewChat(assistantId = "", modelId = "m"))
        assertEquals("", omittedWs.assistantId)
        assertEquals(listOf("workenv"), omittedWs.config?.localTools)
        assertEquals("strict", omittedWs.config?.sandboxMode)

        // 2. 模拟旧版客户端 encodeDefaults=true 携带整包默认 SessionConfig，绝不冲毁全局 strict/regexEnabled=false/88
        val fromLegacy = send.create(
            NewChat(
                assistantId = "",
                modelId = "m",
                workspace = SessionConfig(workspaceId = "ws-2", workspaceCwd = "/tmp/ws2", presetId = "p-legacy"),
            ),
        )
        assertEquals("", fromLegacy.assistantId)
        assertEquals("ws-2", fromLegacy.config?.workspaceId)
        assertEquals("/tmp/ws2", fromLegacy.config?.workspaceCwd)
        assertEquals("p-legacy", fromLegacy.config?.presetId)
        assertEquals("strict", fromLegacy.config?.sandboxMode)
        assertEquals(false, fromLegacy.config?.regexEnabled)
        assertEquals(true, fromLegacy.config?.autoCheckpoints)
        assertEquals(88, fromLegacy.config?.compressTriggerPercent)

        // 3. 显式空数组/false 草稿补丁胜过全局与工作区默认
        val explicitEmpty = send.create(
            NewChat(
                assistantId = "",
                modelId = "m",
                workspaceId = "default",
                draftConfig = JsonObject(mapOf(
                    "localTools" to JsonArray(emptyList()),
                    "autoCheckpoints" to JsonPrimitive(false),
                )),
            ),
        )
        assertEquals(emptyList<String>(), explicitEmpty.config?.localTools)
        assertEquals(false, explicitEmpty.config?.autoCheckpoints)

        // 4. 反例：脏草稿（Class B 凭据键 / compressRatio=0）必须抛出 IllegalArgumentException
        assertThrows(IllegalArgumentException::class.java) {
            kotlinx.coroutines.runBlocking {
                send.create(NewChat(assistantId = "", modelId = "m", draftConfig = JsonObject(mapOf("apiKey" to JsonPrimitive("sk-leak")))))
            }
        }
        assertThrows(IllegalArgumentException::class.java) {
            kotlinx.coroutines.runBlocking {
                send.create(NewChat(assistantId = "", modelId = "m", draftConfig = JsonObject(mapOf("compressRatio" to JsonPrimitive(0)))))
            }
        }
    }
}

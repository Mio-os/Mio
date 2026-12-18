package com.mine.mio.core.model

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonObject

/** 缺键继承。null 清空可选绑定，空数组与 false 都是本层显式值。 */
@Serializable
data class AgentConfigOverrides(val fields: JsonObject = JsonObject(emptyMap()))

@Serializable
enum class AgentConfigScope { BUILTIN, GLOBAL, WORKSPACE, SESSION, AUTOMATION }

@Serializable
data class AgentConfigSource(val scope: AgentConfigScope, val ownerId: String = "")

/** 一份完整基线及每个字段的来源。会话出生时保存这份值，后续解析只叠加本层覆盖。 */
@Serializable
data class AgentConfigBaseline(
    val values: SessionConfig,
    val sources: Map<String, AgentConfigSource>,
)

/** 工作区默认配置视图：生效配置（Global ⊕ Workspace 覆写）与本工作区显式稀疏覆写键。 */
@Serializable
data class WorkspaceConfig(
    val effective: SessionConfig = SessionConfig(),
    val overrides: JsonObject = JsonObject(emptyMap()),
)

/** 会话持久化契约：出生基线与本会话覆盖分开保存。 */
@Serializable
data class FrozenAgentConfig(
    val baseline: AgentConfigBaseline,
    val overrides: AgentConfigOverrides = AgentConfigOverrides(),
)

package com.mine.mio.core.tools.local.appconfig

import com.mine.mio.core.model.Assistant
import com.mine.mio.core.model.KnowledgeBase
import com.mine.mio.core.model.McpServer
import com.mine.mio.core.model.ModelInfo
import com.mine.mio.core.model.PresetEntry
import com.mine.mio.core.model.Provider
import com.mine.mio.core.model.RegexScript
import com.mine.mio.core.model.SessionConfig
import com.mine.mio.core.model.TavernPreset
import com.mine.mio.core.model.VoiceProfile
import com.mine.mio.core.model.WorkEnv
import com.mine.mio.core.model.WorkEnvExtension
import com.mine.mio.core.model.generation.AdvancedImageProfile
import com.mine.mio.core.model.generation.VideoProfile
import kotlinx.serialization.descriptors.SerialDescriptor
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/**
 * 防漂移机械门禁：通过 kotlinx.serialization 的 SerialDescriptor 自动核对全量核心与扩展领域模型字段。
 * 模型新增任何字段后，必须在对应配置域的 FieldSpec 中注册或列入显式 IGNORED 白名单，否则单测红灯。
 */
class AppConfigDriftGateTest {

    private fun SerialDescriptor.elementNames(): Set<String> =
        (0 until elementsCount).map { getElementName(it) }.toSet()

    private fun List<FieldSpec>.coveredModelProperties(): Set<String> =
        map { it.modelProperty ?: snakeToCamel(it.name) }.toSet()

    private fun assertNoModelDrift(
        domain: String,
        descriptor: SerialDescriptor,
        fields: List<FieldSpec>,
        ignored: Set<String> = emptySet(),
    ) {
        val modelProps = descriptor.elementNames()
        val covered = fields.coveredModelProperties()
        val missing = modelProps - covered - ignored
        assertTrue(
            missing.isEmpty(),
            "配置域 `$domain` 与模型 ${descriptor.serialName} 产生漂移，以下新字段未在 FieldSpec 注册也未在白名单声明：$missing",
        )
    }

    @Test
    fun `核心域模型全字段防漂移（Assistant、SessionConfig、Preset、Regex）`() {
        val registry = buildConfigDomainRegistry(appConfigTestDeps())
        assertNoModelDrift("assistant", Assistant.serializer().descriptor, AssistantPatch.FIELDS, ignored = setOf("id"))
        assertNoModelDrift("session_config", SessionConfig.serializer().descriptor, SessionConfigPatch.FIELDS)
        assertNoModelDrift("preset", TavernPreset.serializer().descriptor, registry.find("preset")!!.fields, ignored = setOf("id", "entries"))
        assertNoModelDrift(
            "preset_entry",
            PresetEntry.serializer().descriptor,
            registry.find("preset_entry")!!.fields,
            ignored = setOf("entryIndex", "identifier", "systemPrompt", "marker", "forbidOverrides"),
        )
        assertNoModelDrift(
            "regex",
            RegexScript.serializer().descriptor,
            registry.find("regex")!!.fields,
            ignored = setOf("id", "scope", "sortOrder"),
        )
    }

    @Test
    fun `扩展域模型全字段防漂移（Provider、Model、KB、WorkEnv、MCP、Voice、Media）`() {
        val registry = buildConfigDomainRegistry(fullExtendedTestDeps().deps)
        assertNoModelDrift(
            "provider",
            Provider.serializer().descriptor,
            registry.find("provider")!!.fields,
            ignored = setOf("id", "kind"),
        )
        assertNoModelDrift(
            "model",
            ModelInfo.serializer().descriptor,
            registry.find("model")!!.fields,
            ignored = setOf("id", "providerName"),
        )
        assertNoModelDrift(
            "knowledge_base",
            KnowledgeBase.serializer().descriptor,
            registry.find("knowledge_base")!!.fields,
            ignored = setOf("id", "createdAt"),
        )
        assertNoModelDrift(
            "workenv",
            WorkEnv.serializer().descriptor,
            registry.find("workenv")!!.fields,
            ignored = setOf("id", "createdAt", "updatedAt"),
        )
        assertNoModelDrift(
            "workenv_extension",
            WorkEnvExtension.serializer().descriptor,
            registry.find("workenv")!!.fields,
        )
        assertNoModelDrift(
            "mcp_server",
            McpServer.serializer().descriptor,
            registry.find("mcp_server")!!.fields,
            ignored = setOf("id"),
        )
        assertNoModelDrift(
            "voice_profile",
            VoiceProfile.serializer().descriptor,
            registry.find("voice_profile")!!.fields,
            ignored = setOf("id"),
        )
        assertNoModelDrift(
            "advanced_image_profile",
            AdvancedImageProfile.serializer().descriptor,
            registry.find("advanced_image_profile")!!.fields,
            ignored = setOf("id", "workflow"),
        )
        assertNoModelDrift(
            "video_profile",
            VideoProfile.serializer().descriptor,
            registry.find("video_profile")!!.fields,
            ignored = setOf("id", "workflow"),
        )
    }
}

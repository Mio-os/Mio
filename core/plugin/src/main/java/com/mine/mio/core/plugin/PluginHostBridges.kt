package com.mine.mio.core.plugin

import com.mine.mio.core.domain.tool.PluginAgentSendInput
import com.mine.mio.core.domain.tool.PluginAgentSendResult
import com.mine.mio.core.domain.tool.PluginAgentStatus
import com.mine.mio.core.domain.tool.PluginAppendMessageInput
import com.mine.mio.core.domain.tool.PluginAssistantConfigSummary
import com.mine.mio.core.domain.tool.PluginAssistantSummary
import com.mine.mio.core.domain.tool.PluginCreateAssistantInput
import com.mine.mio.core.domain.tool.PluginCreateSessionInput
import com.mine.mio.core.domain.tool.PluginHostApi
import com.mine.mio.core.domain.tool.PluginMessageSummary
import com.mine.mio.core.domain.tool.PluginModelSummary
import com.mine.mio.core.domain.tool.PluginPermission
import com.mine.mio.core.domain.tool.PluginSessionSummary
import com.mine.mio.core.domain.tool.PluginUpdateAssistantInput
import com.mine.mio.core.domain.tool.PluginUpdateSessionInput
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.builtins.nullable
import kotlinx.serialization.json.Json

// 宿主内部 API 权限门控桥（core:plugin）：
// 严格按 manifest.permissions 按需挂载，未声明的权限在 JS 沙箱中一律为 undefined，绝不静默放行。
internal object PluginHostBridges {
    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }

    @Serializable
    private data class ListSessionsArgs(val assistantId: String? = null, val limit: Int = 50)

    @Serializable
    private data class ListMessagesArgs(val limit: Int = 50, val role: String? = null)

    fun forPlugin(manifest: PluginManifest, hostApi: PluginHostApi?): Map<String, PluginBridge> {
        if (hostApi == null) return emptyMap()
        val perms = manifest.permissions.toSet()
        return buildMap {
            put("__mio_log", PluginBridge { args ->
                hostApi.log(manifest.id, args.getOrNull(0).orEmpty(), args.getOrNull(1).orEmpty())
                "ok"
            })
            if (PluginPermission.SESSIONS_READ.key in perms) putSessionRead(hostApi)
            if (PluginPermission.SESSIONS_WRITE.key in perms) putSessionWrite(hostApi)
            if (PluginPermission.ASSISTANTS_READ.key in perms) putAssistantRead(hostApi)
            if (PluginPermission.ASSISTANTS_WRITE.key in perms) putAssistantWrite(hostApi)
            if (PluginPermission.MODELS_READ.key in perms) putModelRead(hostApi)
            if (PluginPermission.MESSAGES_READ.key in perms) putMessageRead(hostApi)
            if (PluginPermission.MESSAGES_WRITE.key in perms) putMessageWrite(hostApi)
            if (PluginPermission.AGENT_SEND.key in perms) putAgentSend(manifest.id, hostApi)
            putAll(PluginExtendedBridges.forPlugin(manifest, hostApi.extended))
            putAll(PluginMediaBridges.forPlugin(manifest, hostApi.media))
            putAll(PluginVoiceBridges.forPlugin(manifest, hostApi.voice))
            putAll(PluginWorkspaceBridges.forPlugin(manifest, hostApi.workspace))
            putAll(PluginConfigBridges.forPlugin(manifest, hostApi.configAndProviders))
            putAll(PluginSystemBridges.forPlugin(manifest, hostApi.system))
        }
    }

    private fun MutableMap<String, PluginBridge>.putSessionRead(api: PluginHostApi) {
        put("__mio_sessions_list", PluginBridge { args ->
            val q = decodeOrDefault(args.getOrNull(0), ListSessionsArgs())
            val list = runBlocking { api.listSessions(q.assistantId?.ifBlank { null }, q.limit.coerceIn(1, 200)) }
            json.encodeToString(ListSerializer(PluginSessionSummary.serializer()), list)
        })
        put("__mio_sessions_get", PluginBridge { args ->
            val id = requireArg(args, 0, "mio.sessions.get", "sessionId")
            val item = runBlocking { api.getSession(id) }
            json.encodeToString(PluginSessionSummary.serializer().nullable, item)
        })
    }

    private fun MutableMap<String, PluginBridge>.putSessionWrite(api: PluginHostApi) {
        put("__mio_sessions_create", PluginBridge { args ->
            val input = decodeOrDefault(args.getOrNull(0), PluginCreateSessionInput())
            val created = runBlocking { api.createSession(input) }
            json.encodeToString(PluginSessionSummary.serializer(), created)
        })
        put("__mio_sessions_update", PluginBridge { args ->
            val id = requireArg(args, 0, "mio.sessions.update", "sessionId")
            val patch = decodeOrDefault(args.getOrNull(1), PluginUpdateSessionInput())
            val updated = runBlocking { api.updateSession(id, patch) }
            json.encodeToString(PluginSessionSummary.serializer(), updated)
        })
        put("__mio_sessions_delete", PluginBridge { args ->
            val id = requireArg(args, 0, "mio.sessions.delete", "sessionId")
            if (runBlocking { api.deleteSession(id) }) "true" else "false"
        })
    }

    private fun MutableMap<String, PluginBridge>.putAssistantRead(api: PluginHostApi) {
        put("__mio_assistants_list", PluginBridge {
            json.encodeToString(ListSerializer(PluginAssistantSummary.serializer()), runBlocking { api.listAssistants() })
        })
        put("__mio_assistants_get", PluginBridge { args ->
            val id = requireArg(args, 0, "mio.assistants.get", "assistantId")
            json.encodeToString(PluginAssistantSummary.serializer().nullable, runBlocking { api.getAssistant(id) })
        })
        put("__mio_assistants_default", PluginBridge {
            json.encodeToString(PluginAssistantSummary.serializer().nullable, runBlocking { api.getDefaultAssistant() })
        })
        put("__mio_assistants_config", PluginBridge { args ->
            val id = requireArg(args, 0, "mio.assistants.getConfig", "assistantId")
            json.encodeToString(PluginAssistantConfigSummary.serializer().nullable, runBlocking { api.getAssistantConfig(id) })
        })
    }

    private fun MutableMap<String, PluginBridge>.putAssistantWrite(api: PluginHostApi) {
        put("__mio_assistants_create", PluginBridge { args ->
            val input = decodeRequired<PluginCreateAssistantInput>(args.getOrNull(0), "mio.assistants.create")
            json.encodeToString(PluginAssistantSummary.serializer(), runBlocking { api.createAssistant(input) })
        })
        put("__mio_assistants_update", PluginBridge { args ->
            val id = requireArg(args, 0, "mio.assistants.update", "assistantId")
            val patch = decodeOrDefault(args.getOrNull(1), PluginUpdateAssistantInput())
            json.encodeToString(PluginAssistantSummary.serializer(), runBlocking { api.updateAssistant(id, patch) })
        })
        put("__mio_assistants_delete", PluginBridge { args ->
            val id = requireArg(args, 0, "mio.assistants.delete", "assistantId")
            if (runBlocking { api.deleteAssistant(id) }) "true" else "false"
        })
    }

    private fun MutableMap<String, PluginBridge>.putModelRead(api: PluginHostApi) {
        put("__mio_models_list", PluginBridge {
            json.encodeToString(ListSerializer(PluginModelSummary.serializer()), runBlocking { api.listModels() })
        })
        put("__mio_models_default", PluginBridge {
            json.encodeToString(PluginModelSummary.serializer().nullable, runBlocking { api.getDefaultModel() })
        })
    }

    private fun MutableMap<String, PluginBridge>.putMessageRead(api: PluginHostApi) {
        put("__mio_messages_list", PluginBridge { args ->
            val sessionId = requireArg(args, 0, "mio.messages.list", "sessionId")
            val q = decodeOrDefault(args.getOrNull(1), ListMessagesArgs())
            val list = runBlocking { api.listMessages(sessionId, q.limit.coerceIn(1, 200), q.role?.ifBlank { null }) }
            json.encodeToString(ListSerializer(PluginMessageSummary.serializer()), list)
        })
        put("__mio_messages_get", PluginBridge { args ->
            val sessionId = requireArg(args, 0, "mio.messages.get", "sessionId")
            val messageId = requireArg(args, 1, "mio.messages.get", "messageId")
            json.encodeToString(PluginMessageSummary.serializer().nullable, runBlocking { api.getMessage(sessionId, messageId) })
        })
    }

    private fun MutableMap<String, PluginBridge>.putMessageWrite(api: PluginHostApi) {
        put("__mio_messages_append", PluginBridge { args ->
            val sessionId = requireArg(args, 0, "mio.messages.append", "sessionId")
            val input = decodeRequired<PluginAppendMessageInput>(args.getOrNull(1), "mio.messages.append")
            json.encodeToString(PluginMessageSummary.serializer(), runBlocking { api.appendMessage(sessionId, input) })
        })
        put("__mio_messages_delete", PluginBridge { args ->
            val sessionId = requireArg(args, 0, "mio.messages.delete", "sessionId")
            val messageId = requireArg(args, 1, "mio.messages.delete", "messageId")
            if (runBlocking { api.deleteMessage(sessionId, messageId) }) "true" else "false"
        })
    }

    private fun MutableMap<String, PluginBridge>.putAgentSend(pluginId: String, api: PluginHostApi) {
        put("__mio_agent_send", PluginBridge { args ->
            val sessionId = requireArg(args, 0, "mio.agent.send", "sessionId")
            val input = decodeRequired<PluginAgentSendInput>(args.getOrNull(1), "mio.agent.send")
            val res = runBlocking { api.sendAgentMessage(pluginId, sessionId, input) }
            json.encodeToString(PluginAgentSendResult.serializer(), res)
        })
        put("__mio_agent_stop", PluginBridge { args ->
            val sessionId = requireArg(args, 0, "mio.agent.stop", "sessionId")
            if (runBlocking { api.stopAgent(sessionId) }) "true" else "false"
        })
        put("__mio_agent_status", PluginBridge { args ->
            val sessionId = requireArg(args, 0, "mio.agent.status", "sessionId")
            json.encodeToString(PluginAgentStatus.serializer(), runBlocking { api.agentStatus(sessionId) })
        })
    }

    private fun requireArg(args: List<String>, index: Int, apiName: String, param: String): String {
        val value = args.getOrNull(index).orEmpty().trim()
        if (value.isBlank()) throw PluginException("$apiName 缺少参数 $param")
        return value
    }

    private inline fun <reified T> decodeOrDefault(raw: String?, fallback: T): T {
        if (raw.isNullOrBlank() || raw == "undefined" || raw == "null") return fallback
        return try {
            json.decodeFromString(raw)
        } catch (e: Throwable) {
            throw PluginException("参数 JSON 格式非法：${e.message ?: "格式错误"}")
        }
    }

    private inline fun <reified T> decodeRequired(raw: String?, apiName: String): T {
        if (raw.isNullOrBlank() || raw == "undefined" || raw == "null") {
            throw PluginException("$apiName 缺少必填对象参数")
        }
        return try {
            json.decodeFromString(raw)
        } catch (e: Throwable) {
            throw PluginException("$apiName 参数格式非法：${e.message ?: "JSON 错误"}")
        }
    }

    // 按需装配现代异步 mio.* 宿主命名空间：只有当对应底层桥已按权限注册时才挂载，未授权方法一律为 undefined。
    val MIO_HOST_PREAMBLE: String = """
        mio.log = {
          info: (msg) => (__mio_has("__mio_log") ? __mio_call("__mio_log", ["info", String(msg ?? "")]) : Promise.resolve()),
          warn: (msg) => (__mio_has("__mio_log") ? __mio_call("__mio_log", ["warn", String(msg ?? "")]) : Promise.resolve()),
          error: (msg) => (__mio_has("__mio_log") ? __mio_call("__mio_log", ["error", String(msg ?? "")]) : Promise.resolve())
        };
        (() => {
          const s = {};
          if (__mio_has("__mio_sessions_list")) {
            s.list = async (opts) => JSON.parse(await __mio_call("__mio_sessions_list", [JSON.stringify(opts || {})]));
            s.get = async (id) => JSON.parse(await __mio_call("__mio_sessions_get", [String(id ?? "")]));
          }
          if (__mio_has("__mio_sessions_create")) {
            s.create = async (opts) => JSON.parse(await __mio_call("__mio_sessions_create", [JSON.stringify(opts || {})]));
            s.update = async (id, patch) => JSON.parse(await __mio_call("__mio_sessions_update", [String(id ?? ""), JSON.stringify(patch || {})]));
            s.delete = async (id) => (await __mio_call("__mio_sessions_delete", [String(id ?? "")])) === "true";
          }
          if (Object.keys(s).length > 0) mio.sessions = s;

          const a = {};
          if (__mio_has("__mio_assistants_list")) {
            a.list = async () => JSON.parse(await __mio_call("__mio_assistants_list", []));
            a.get = async (id) => JSON.parse(await __mio_call("__mio_assistants_get", [String(id ?? "")]));
            a.getDefault = async () => JSON.parse(await __mio_call("__mio_assistants_default", []));
            a.getConfig = async (id) => JSON.parse(await __mio_call("__mio_assistants_config", [String(id ?? "")]));
          }
          if (__mio_has("__mio_assistants_create")) {
            a.create = async (opts) => JSON.parse(await __mio_call("__mio_assistants_create", [JSON.stringify(opts || {})]));
            a.update = async (id, patch) => JSON.parse(await __mio_call("__mio_assistants_update", [String(id ?? ""), JSON.stringify(patch || {})]));
            a.delete = async (id) => (await __mio_call("__mio_assistants_delete", [String(id ?? "")])) === "true";
          }
          if (Object.keys(a).length > 0) mio.assistants = a;

          if (__mio_has("__mio_models_list")) {
            mio.models = {
              list: async () => JSON.parse(await __mio_call("__mio_models_list", [])),
              getDefault: async () => JSON.parse(await __mio_call("__mio_models_default", []))
            };
          }

          const m = {};
          if (__mio_has("__mio_messages_list")) {
            m.list = async (sid, opts) => JSON.parse(await __mio_call("__mio_messages_list", [String(sid ?? ""), JSON.stringify(opts || {})]));
            m.get = async (sid, mid) => JSON.parse(await __mio_call("__mio_messages_get", [String(sid ?? ""), String(mid ?? "")]));
          }
          if (__mio_has("__mio_messages_append")) {
            m.append = async (sid, opts) => JSON.parse(await __mio_call("__mio_messages_append", [String(sid ?? ""), JSON.stringify(opts || {})]));
            m.delete = async (sid, mid) => (await __mio_call("__mio_messages_delete", [String(sid ?? ""), String(mid ?? "")])) === "true";
          }
          if (Object.keys(m).length > 0) mio.messages = m;

          if (__mio_has("__mio_agent_send")) {
            mio.agent = {
              send: async (sid, opts) => JSON.parse(await __mio_call("__mio_agent_send", [String(sid ?? ""), JSON.stringify(opts || {})])),
              stop: async (sid) => (await __mio_call("__mio_agent_stop", [String(sid ?? "")])) === "true",
              status: async (sid) => JSON.parse(await __mio_call("__mio_agent_status", [String(sid ?? "")]))
            };
          }
        })();
    """.trimIndent()
}

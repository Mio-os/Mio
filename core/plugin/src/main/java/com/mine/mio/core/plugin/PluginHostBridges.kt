package com.mine.mio.core.plugin

import com.mine.mio.core.domain.tool.PluginAgentCompactResult
import com.mine.mio.core.domain.tool.PluginAgentRegenerateResult
import com.mine.mio.core.domain.tool.PluginAgentSendInput
import com.mine.mio.core.domain.tool.PluginAgentSendResult
import com.mine.mio.core.domain.tool.PluginAgentStatus
import com.mine.mio.core.domain.tool.PluginAgentSteerInput
import com.mine.mio.core.domain.tool.PluginAgentSteerResult
import com.mine.mio.core.domain.tool.PluginAgentTaskInput
import com.mine.mio.core.domain.tool.PluginAgentTaskResult
import com.mine.mio.core.domain.tool.PluginAppendMessageInput
import com.mine.mio.core.domain.tool.PluginAssistantConfigSummary
import com.mine.mio.core.domain.tool.PluginAssistantSummary
import com.mine.mio.core.domain.tool.PluginCreateAssistantInput
import com.mine.mio.core.domain.tool.PluginCreateSessionInput
import com.mine.mio.core.domain.tool.PluginHostApi
import com.mine.mio.core.domain.tool.PluginLlmCompleteInput
import com.mine.mio.core.domain.tool.PluginLlmCompleteResult
import com.mine.mio.core.domain.tool.PluginMessageSummary
import com.mine.mio.core.domain.tool.PluginModelSummary
import com.mine.mio.core.domain.tool.PluginPermission
import com.mine.mio.core.domain.tool.PluginSessionSummary
import com.mine.mio.core.domain.tool.PluginUpdateAssistantInput
import com.mine.mio.core.domain.tool.PluginUpdateSessionInput
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.builtins.nullable
import kotlinx.serialization.json.JsonObject

// 宿主内部 API 权限门控桥（core:plugin）：基于 PluginBridgeGroup 单源声明，未授权方法一律为 undefined。
internal object PluginHostBridges {
    private val json = PluginBridgeCodec.json

    @Serializable
    private data class ListSessionsArgs(val assistantId: String? = null, val limit: Int = 50)

    @Serializable
    private data class ListMessagesArgs(val limit: Int = 50, val role: String? = null)

    private fun groupsFor(
        pluginId: String,
        api: PluginHostApi?,
        permissions: Collection<String> = emptyList(),
    ): List<PluginBridgeGroup> = listOf(
        PluginBridgeGroup(
            namespace = "log",
            methods = listOf(
                PluginBridgeMethod(
                    method = "info",
                    bridgeName = "__mio_log",
                    customJs = { b -> """(msg) => __mio_call("$b", ["info", String(msg ?? "")])""" },
                    handler = PluginBridge { args ->
                        checkNotNull(api).log(pluginId, args.getOrNull(0).orEmpty(), args.getOrNull(1).orEmpty())
                        "ok"
                    },
                ),
                PluginBridgeMethod(
                    method = "warn",
                    bridgeName = "__mio_log",
                    registerBridge = false,
                    customJs = { b -> """(msg) => __mio_call("$b", ["warn", String(msg ?? "")])""" },
                ),
                PluginBridgeMethod(
                    method = "error",
                    bridgeName = "__mio_log",
                    registerBridge = false,
                    customJs = { b -> """(msg) => __mio_call("$b", ["error", String(msg ?? "")])""" },
                ),
            ),
        ),
        PluginBridgeGroup(
            namespace = "sessions",
            methods = listOf(
                PluginBridgeMethod("list", "__mio_sessions_list", PluginPermission.SESSIONS_READ.key, argMode = PluginBridgeArgMode.JSON_OBJECT,
                    handler = PluginBridge { args ->
                        val q = PluginBridgeCodec.decodeOrDefault(args.getOrNull(0), ListSessionsArgs())
                        json.encodeToString(ListSerializer(PluginSessionSummary.serializer()), checkNotNull(api).listSessions(q.assistantId?.ifBlank { null }, q.limit.coerceIn(1, 200)))
                    }),
                PluginBridgeMethod("get", "__mio_sessions_get", PluginPermission.SESSIONS_READ.key, argMode = PluginBridgeArgMode.STRING_ARGS,
                    handler = PluginBridge { args ->
                        val id = PluginBridgeCodec.requireArg(args, 0, "mio.sessions.get", "sessionId")
                        json.encodeToString(PluginSessionSummary.serializer().nullable, checkNotNull(api).getSession(id))
                    }),
                PluginBridgeMethod("getConfig", "__mio_sessions_get_config", PluginPermission.SESSIONS_READ.key, argMode = PluginBridgeArgMode.STRING_ARGS,
                    handler = PluginBridge { args ->
                        val id = PluginBridgeCodec.requireArg(args, 0, "mio.sessions.getConfig", "sessionId")
                        json.encodeToString(JsonObject.serializer().nullable, checkNotNull(api).getSessionConfig(id))
                    }),
                PluginBridgeMethod("create", "__mio_sessions_create", PluginPermission.SESSIONS_WRITE.key, argMode = PluginBridgeArgMode.JSON_OBJECT,
                    handler = PluginBridge { args ->
                        val input = PluginBridgeCodec.decodeOrDefault(args.getOrNull(0), PluginCreateSessionInput())
                        json.encodeToString(PluginSessionSummary.serializer(), checkNotNull(api).createSession(input))
                    }),
                PluginBridgeMethod("update", "__mio_sessions_update", PluginPermission.SESSIONS_WRITE.key, argMode = PluginBridgeArgMode.ID_AND_JSON,
                    handler = PluginBridge { args ->
                        val id = PluginBridgeCodec.requireArg(args, 0, "mio.sessions.update", "sessionId")
                        val patch = PluginBridgeCodec.decodeOrDefault(args.getOrNull(1), PluginUpdateSessionInput())
                        json.encodeToString(PluginSessionSummary.serializer(), checkNotNull(api).updateSession(id, patch))
                    }),
                PluginBridgeMethod("updateConfig", "__mio_sessions_update_config", PluginPermission.SESSIONS_WRITE.key, argMode = PluginBridgeArgMode.ID_AND_JSON,
                    handler = PluginBridge { args ->
                        val id = PluginBridgeCodec.requireArg(args, 0, "mio.sessions.updateConfig", "sessionId")
                        val patch = PluginBridgeCodec.decodeRequired<JsonObject>(args.getOrNull(1), "mio.sessions.updateConfig")
                        json.encodeToString(JsonObject.serializer(), checkNotNull(api).updateSessionConfig(id, patch))
                    }),
                PluginBridgeMethod("delete", "__mio_sessions_delete", PluginPermission.SESSIONS_WRITE.key,
                    argMode = PluginBridgeArgMode.STRING_ARGS, returnMode = PluginBridgeReturnMode.BOOLEAN,
                    handler = PluginBridge { args ->
                        val id = PluginBridgeCodec.requireArg(args, 0, "mio.sessions.delete", "sessionId")
                        if (checkNotNull(api).deleteSession(id)) "true" else "false"
                    }),
            ),
        ),
        PluginBridgeGroup(
            namespace = "assistants",
            methods = listOf(
                PluginBridgeMethod("list", "__mio_assistants_list", PluginPermission.ASSISTANTS_READ.key, argMode = PluginBridgeArgMode.NONE,
                    handler = PluginBridge { json.encodeToString(ListSerializer(PluginAssistantSummary.serializer()), checkNotNull(api).listAssistants()) }),
                PluginBridgeMethod("get", "__mio_assistants_get", PluginPermission.ASSISTANTS_READ.key, argMode = PluginBridgeArgMode.STRING_ARGS,
                    handler = PluginBridge { args ->
                        val id = PluginBridgeCodec.requireArg(args, 0, "mio.assistants.get", "assistantId")
                        json.encodeToString(PluginAssistantSummary.serializer().nullable, checkNotNull(api).getAssistant(id))
                    }),
                PluginBridgeMethod("getDefault", "__mio_assistants_default", PluginPermission.ASSISTANTS_READ.key, argMode = PluginBridgeArgMode.NONE,
                    handler = PluginBridge { json.encodeToString(PluginAssistantSummary.serializer().nullable, checkNotNull(api).getDefaultAssistant()) }),
                PluginBridgeMethod("getConfig", "__mio_assistants_config", PluginPermission.ASSISTANTS_READ.key, argMode = PluginBridgeArgMode.STRING_ARGS,
                    handler = PluginBridge { args ->
                        val id = PluginBridgeCodec.requireArg(args, 0, "mio.assistants.getConfig", "assistantId")
                        json.encodeToString(PluginAssistantConfigSummary.serializer().nullable, checkNotNull(api).getAssistantConfig(id))
                    }),
                PluginBridgeMethod("create", "__mio_assistants_create", PluginPermission.ASSISTANTS_WRITE.key, argMode = PluginBridgeArgMode.JSON_OBJECT,
                    handler = PluginBridge { args ->
                        val input = PluginBridgeCodec.decodeRequired<PluginCreateAssistantInput>(args.getOrNull(0), "mio.assistants.create")
                        json.encodeToString(PluginAssistantSummary.serializer(), checkNotNull(api).createAssistant(input))
                    }),
                PluginBridgeMethod("update", "__mio_assistants_update", PluginPermission.ASSISTANTS_WRITE.key, argMode = PluginBridgeArgMode.ID_AND_JSON,
                    handler = PluginBridge { args ->
                        val id = PluginBridgeCodec.requireArg(args, 0, "mio.assistants.update", "assistantId")
                        val patch = PluginBridgeCodec.decodeOrDefault(args.getOrNull(1), PluginUpdateAssistantInput())
                        json.encodeToString(PluginAssistantSummary.serializer(), checkNotNull(api).updateAssistant(id, patch))
                    }),
                PluginBridgeMethod("delete", "__mio_assistants_delete", PluginPermission.ASSISTANTS_WRITE.key,
                    argMode = PluginBridgeArgMode.STRING_ARGS, returnMode = PluginBridgeReturnMode.BOOLEAN,
                    handler = PluginBridge { args ->
                        val id = PluginBridgeCodec.requireArg(args, 0, "mio.assistants.delete", "assistantId")
                        if (checkNotNull(api).deleteAssistant(id)) "true" else "false"
                    }),
            ),
        ),
        PluginBridgeGroup(
            namespace = "models",
            methods = listOf(
                PluginBridgeMethod("list", "__mio_models_list", PluginPermission.MODELS_READ.key, argMode = PluginBridgeArgMode.NONE,
                    handler = PluginBridge { json.encodeToString(ListSerializer(PluginModelSummary.serializer()), checkNotNull(api).listModels()) }),
                PluginBridgeMethod("getDefault", "__mio_models_default", PluginPermission.MODELS_READ.key, argMode = PluginBridgeArgMode.NONE,
                    handler = PluginBridge { json.encodeToString(PluginModelSummary.serializer().nullable, checkNotNull(api).getDefaultModel()) }),
            ),
        ),
        PluginBridgeGroup(
            namespace = "messages",
            methods = listOf(
                PluginBridgeMethod("list", "__mio_messages_list", PluginPermission.MESSAGES_READ.key, argMode = PluginBridgeArgMode.ID_AND_JSON,
                    handler = PluginBridge { args ->
                        val sessionId = PluginBridgeCodec.requireArg(args, 0, "mio.messages.list", "sessionId")
                        val q = PluginBridgeCodec.decodeOrDefault(args.getOrNull(1), ListMessagesArgs())
                        json.encodeToString(ListSerializer(PluginMessageSummary.serializer()), checkNotNull(api).listMessages(sessionId, q.limit.coerceIn(1, 200), q.role?.ifBlank { null }))
                    }),
                PluginBridgeMethod("get", "__mio_messages_get", PluginPermission.MESSAGES_READ.key, argMode = PluginBridgeArgMode.STRING_ARGS,
                    handler = PluginBridge { args ->
                        val sessionId = PluginBridgeCodec.requireArg(args, 0, "mio.messages.get", "sessionId")
                        val messageId = PluginBridgeCodec.requireArg(args, 1, "mio.messages.get", "messageId")
                        json.encodeToString(PluginMessageSummary.serializer().nullable, checkNotNull(api).getMessage(sessionId, messageId))
                    }),
                PluginBridgeMethod("append", "__mio_messages_append", PluginPermission.MESSAGES_WRITE.key, argMode = PluginBridgeArgMode.ID_AND_JSON,
                    handler = PluginBridge { args ->
                        val sessionId = PluginBridgeCodec.requireArg(args, 0, "mio.messages.append", "sessionId")
                        val input = PluginBridgeCodec.decodeRequired<PluginAppendMessageInput>(args.getOrNull(1), "mio.messages.append")
                        json.encodeToString(PluginMessageSummary.serializer(), checkNotNull(api).appendMessage(sessionId, input))
                    }),
                PluginBridgeMethod("delete", "__mio_messages_delete", PluginPermission.MESSAGES_WRITE.key,
                    argMode = PluginBridgeArgMode.STRING_ARGS, returnMode = PluginBridgeReturnMode.BOOLEAN,
                    handler = PluginBridge { args ->
                        val sessionId = PluginBridgeCodec.requireArg(args, 0, "mio.messages.delete", "sessionId")
                        val messageId = PluginBridgeCodec.requireArg(args, 1, "mio.messages.delete", "messageId")
                        if (checkNotNull(api).deleteMessage(sessionId, messageId)) "true" else "false"
                    }),
            ),
        ),
        PluginBridgeGroup(
            namespace = "agent",
            methods = listOf(
                PluginBridgeMethod("send", "__mio_agent_send", PluginPermission.AGENT_SEND.key, argMode = PluginBridgeArgMode.ID_AND_JSON,
                    handler = PluginBridge { args ->
                        val sessionId = PluginBridgeCodec.requireArg(args, 0, "mio.agent.send", "sessionId")
                        val input = PluginBridgeCodec.decodeRequired<PluginAgentSendInput>(args.getOrNull(1), "mio.agent.send")
                        json.encodeToString(PluginAgentSendResult.serializer(), checkNotNull(api).sendAgentMessage(pluginId, sessionId, input))
                    }),
                PluginBridgeMethod("stop", "__mio_agent_stop", PluginPermission.AGENT_SEND.key,
                    argMode = PluginBridgeArgMode.STRING_ARGS, returnMode = PluginBridgeReturnMode.BOOLEAN,
                    handler = PluginBridge { args ->
                        val sessionId = PluginBridgeCodec.requireArg(args, 0, "mio.agent.stop", "sessionId")
                        if (checkNotNull(api).stopAgent(sessionId)) "true" else "false"
                    }),
                PluginBridgeMethod("status", "__mio_agent_status", PluginPermission.AGENT_SEND.key, argMode = PluginBridgeArgMode.STRING_ARGS,
                    handler = PluginBridge { args ->
                        val sessionId = PluginBridgeCodec.requireArg(args, 0, "mio.agent.status", "sessionId")
                        json.encodeToString(PluginAgentStatus.serializer(), checkNotNull(api).agentStatus(sessionId))
                    }),
                PluginBridgeMethod("steer", "__mio_agent_steer", PluginPermission.AGENT_SEND.key, argMode = PluginBridgeArgMode.ID_AND_JSON,
                    handler = PluginBridge { args ->
                        val sessionId = PluginBridgeCodec.requireArg(args, 0, "mio.agent.steer", "sessionId")
                        val input = PluginBridgeCodec.decodeRequired<PluginAgentSteerInput>(args.getOrNull(1), "mio.agent.steer")
                        json.encodeToString(PluginAgentSteerResult.serializer(), checkNotNull(api).steerAgent(pluginId, sessionId, input))
                    }),
                PluginBridgeMethod(
                    method = "regenerate",
                    bridgeName = "__mio_agent_regenerate",
                    permission = PluginPermission.AGENT_SEND.key,
                    customJs = { b ->
                        """async (sessionId, messageId) => JSON.parse(await __mio_call("$b", [String(sessionId ?? ""), messageId == null ? "" : String(messageId)]))"""
                    },
                    handler = PluginBridge { args ->
                        val sessionId = PluginBridgeCodec.requireArg(args, 0, "mio.agent.regenerate", "sessionId")
                        val messageId = args.getOrNull(1)?.trim()?.takeIf { it.isNotEmpty() }
                        json.encodeToString(PluginAgentRegenerateResult.serializer(), checkNotNull(api).regenerateAgent(pluginId, sessionId, messageId))
                    },
                ),
                PluginBridgeMethod("compact", "__mio_agent_compact", PluginPermission.AGENT_SEND.key, argMode = PluginBridgeArgMode.STRING_ARGS,
                    handler = PluginBridge { args ->
                        val sessionId = PluginBridgeCodec.requireArg(args, 0, "mio.agent.compact", "sessionId")
                        json.encodeToString(PluginAgentCompactResult.serializer(), checkNotNull(api).compactSession(sessionId))
                    }),
                PluginBridgeMethod("runTask", "__mio_agent_run_task", PluginPermission.AGENT_RUN_TASK.key, argMode = PluginBridgeArgMode.JSON_OBJECT,
                    handler = PluginBridge { args ->
                        val input = PluginBridgeCodec.decodeRequired<PluginAgentTaskInput>(args.getOrNull(0), "mio.agent.runTask")
                        val allowToolInvoke = PluginPermission.TOOLS_INVOKE.key in permissions
                        json.encodeToString(
                            PluginAgentTaskResult.serializer(),
                            checkNotNull(api).runAgentTask(pluginId, input, allowToolInvoke),
                        )
                    }),
            ),
        ),
        PluginBridgeGroup(
            namespace = "llm",
            methods = listOf(
                PluginBridgeMethod("complete", "__mio_llm_complete", PluginPermission.LLM_COMPLETE.key, argMode = PluginBridgeArgMode.JSON_OBJECT,
                    handler = PluginBridge { args ->
                        val input = PluginBridgeCodec.decodeRequired<PluginLlmCompleteInput>(args.getOrNull(0), "mio.llm.complete")
                        json.encodeToString(PluginLlmCompleteResult.serializer(), checkNotNull(api).llmComplete(pluginId, input))
                    }),
            ),
        ),
        PluginBridgeGroup(
            namespace = "turn",
            methods = listOf(
                PluginBridgeMethod(
                    method = "reportActivity",
                    bridgeName = TURN_REPORT_ACTIVITY_BRIDGE,
                    permission = PluginPermission.AGENT_HOOKS.key,
                    customJs = { b -> """(label) => __mio_call("$b", [String(label ?? "")])""" },
                    // 默认空操作占位，保证沙箱池 bridgesFingerprint 恒定；进入回合钩子调用时由 PluginAgentHookBridge 覆写为实时上报桥。
                    handler = PluginBridge { "ok" },
                ),
            ),
        ),
    )

    const val TURN_REPORT_ACTIVITY_BRIDGE = "__mio_turn_report_activity"

    fun forPlugin(manifest: PluginManifest, hostApi: PluginHostApi?): Map<String, PluginBridge> {
        if (hostApi == null) {
            return if (PluginPermission.AGENT_HOOKS.key in manifest.permissions) {
                mapOf(TURN_REPORT_ACTIVITY_BRIDGE to PluginBridge { "ok" })
            } else emptyMap()
        }
        return buildMap {
            putAll(groupsFor(manifest.id, hostApi, manifest.permissions).toBridges(manifest.permissions))
            putAll(PluginExtendedBridges.forPlugin(manifest, hostApi.extended))
            putAll(PluginMediaBridges.forPlugin(manifest, hostApi.media))
            putAll(PluginVoiceBridges.forPlugin(manifest, hostApi.voice))
            putAll(PluginWorkspaceBridges.forPlugin(manifest, hostApi.workspace))
            putAll(PluginConfigBridges.forPlugin(manifest, hostApi.configAndProviders))
            putAll(PluginSystemBridges.forPlugin(manifest, hostApi.system))
        }
    }

    val MIO_HOST_PREAMBLE: String =
        "mio.log = { info: () => Promise.resolve(), warn: () => Promise.resolve(), error: () => Promise.resolve() };\n" +
            groupsFor("", null).generateJsPreamble()
}

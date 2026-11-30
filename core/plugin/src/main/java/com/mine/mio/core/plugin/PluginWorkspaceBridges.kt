package com.mine.mio.core.plugin

import com.mine.mio.core.domain.tool.PluginAutomationTaskDto
import com.mine.mio.core.domain.tool.PluginFlowExecutionSummary
import com.mine.mio.core.domain.tool.PluginPermission
import com.mine.mio.core.domain.tool.PluginSessionSummary
import com.mine.mio.core.domain.tool.PluginSkillSummaryDto
import com.mine.mio.core.domain.tool.PluginWorkEnvFileEntryDto
import com.mine.mio.core.domain.tool.PluginWorkEnvFileTextDto
import com.mine.mio.core.domain.tool.PluginWorkEnvSummary
import com.mine.mio.core.domain.tool.PluginWorkspaceApi
import com.mine.mio.core.model.FlowGraph
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.builtins.nullable
import kotlinx.serialization.builtins.serializer

// Batch B 权限门控桥（workenv / flows / automation / skills / sessions.fork），基于 PluginBridgeGroup 单源声明。
internal object PluginWorkspaceBridges {
    private val json = PluginBridgeCodec.json

    @Serializable
    private data class WorkEnvWriteArgs(val envId: String, val path: String, val content: String = "")

    @Serializable
    private data class SkillWriteArgs(val name: String, val path: String = "SKILL.md", val content: String = "")

    private fun groupsFor(api: PluginWorkspaceApi?): List<PluginBridgeGroup> = listOf(
        PluginBridgeGroup(
            namespace = "workenv",
            methods = listOf(
                PluginBridgeMethod("list", "__mio_workenv_list", PluginPermission.WORKENV_READ.key, argMode = PluginBridgeArgMode.NONE,
                    handler = PluginBridge { json.encodeToString(ListSerializer(PluginWorkEnvSummary.serializer()), checkNotNull(api).listWorkEnvs()) }),
                PluginBridgeMethod("listFiles", "__mio_workenv_files", PluginPermission.WORKENV_READ.key, argMode = PluginBridgeArgMode.STRING_ARGS,
                    handler = PluginBridge { args ->
                        val envId = PluginBridgeCodec.requireArg(args, 0, "mio.workenv.listFiles", "envId")
                        json.encodeToString(ListSerializer(PluginWorkEnvFileEntryDto.serializer()).nullable, checkNotNull(api).listWorkEnvFiles(envId, args.getOrNull(1).orEmpty()))
                    }),
                PluginBridgeMethod("readText", "__mio_workenv_read", PluginPermission.WORKENV_READ.key, argMode = PluginBridgeArgMode.STRING_ARGS,
                    handler = PluginBridge { args ->
                        val envId = PluginBridgeCodec.requireArg(args, 0, "mio.workenv.readText", "envId")
                        val path = PluginBridgeCodec.requireArg(args, 1, "mio.workenv.readText", "path")
                        json.encodeToString(PluginWorkEnvFileTextDto.serializer().nullable, checkNotNull(api).readWorkEnvText(envId, path))
                    }),
                PluginBridgeMethod("create", "__mio_workenv_create", PluginPermission.WORKENV_WRITE.key, argMode = PluginBridgeArgMode.STRING_ARGS,
                    handler = PluginBridge { args ->
                        val name = PluginBridgeCodec.requireArg(args, 0, "mio.workenv.create", "name")
                        json.encodeToString(PluginWorkEnvSummary.serializer(), checkNotNull(api).createWorkEnv(name))
                    }),
                PluginBridgeMethod(
                    method = "writeText",
                    bridgeName = "__mio_workenv_write",
                    permission = PluginPermission.WORKENV_WRITE.key,
                    customJs = { b ->
                        """async (envId, path, content) => (await __mio_call("$b", [JSON.stringify({ envId: String(envId ?? ""), path: String(path ?? ""), content: String(content ?? "") })])) === "true""""
                    },
                    handler = PluginBridge { args ->
                        val input = PluginBridgeCodec.decodeRequired<WorkEnvWriteArgs>(args.getOrNull(0), "mio.workenv.writeText")
                        if (checkNotNull(api).writeWorkEnvText(input.envId, input.path, input.content)) "true" else "false"
                    },
                ),
                PluginBridgeMethod("deleteFile", "__mio_workenv_delete", PluginPermission.WORKENV_WRITE.key,
                    argMode = PluginBridgeArgMode.STRING_ARGS, returnMode = PluginBridgeReturnMode.BOOLEAN,
                    handler = PluginBridge { args ->
                        val envId = PluginBridgeCodec.requireArg(args, 0, "mio.workenv.deleteFile", "envId")
                        val path = PluginBridgeCodec.requireArg(args, 1, "mio.workenv.deleteFile", "path")
                        if (checkNotNull(api).deleteWorkEnvFile(envId, path)) "true" else "false"
                    }),
            ),
        ),
        PluginBridgeGroup(
            namespace = "flows",
            methods = listOf(
                PluginBridgeMethod("list", "__mio_flows_list", PluginPermission.FLOWS_READ.key, argMode = PluginBridgeArgMode.NONE,
                    handler = PluginBridge { json.encodeToString(ListSerializer(FlowGraph.serializer()), checkNotNull(api).listFlows()) }),
                PluginBridgeMethod("get", "__mio_flows_get", PluginPermission.FLOWS_READ.key, argMode = PluginBridgeArgMode.STRING_ARGS,
                    handler = PluginBridge { args ->
                        val id = PluginBridgeCodec.requireArg(args, 0, "mio.flows.get", "id")
                        json.encodeToString(FlowGraph.serializer().nullable, checkNotNull(api).getFlow(id))
                    }),
                PluginBridgeMethod("executions", "__mio_flows_executions", PluginPermission.FLOWS_READ.key, argMode = PluginBridgeArgMode.STRING_ARGS,
                    handler = PluginBridge { args ->
                        val sid = PluginBridgeCodec.requireArg(args, 0, "mio.flows.executions", "sessionId")
                        json.encodeToString(ListSerializer(PluginFlowExecutionSummary.serializer()), checkNotNull(api).listFlowExecutions(sid))
                    }),
                PluginBridgeMethod("upsert", "__mio_flows_upsert", PluginPermission.FLOWS_WRITE.key, argMode = PluginBridgeArgMode.JSON_OBJECT,
                    handler = PluginBridge { args ->
                        val g = PluginBridgeCodec.decodeRequired<FlowGraph>(args.getOrNull(0), "mio.flows.upsert")
                        json.encodeToString(FlowGraph.serializer(), checkNotNull(api).saveFlow(g))
                    }),
                PluginBridgeMethod("delete", "__mio_flows_delete", PluginPermission.FLOWS_WRITE.key,
                    argMode = PluginBridgeArgMode.STRING_ARGS, returnMode = PluginBridgeReturnMode.BOOLEAN,
                    handler = PluginBridge { args ->
                        val id = PluginBridgeCodec.requireArg(args, 0, "mio.flows.delete", "id")
                        if (checkNotNull(api).deleteFlow(id)) "true" else "false"
                    }),
            ),
        ),
        PluginBridgeGroup(
            namespace = "automation",
            methods = listOf(
                PluginBridgeMethod("list", "__mio_auto_list", PluginPermission.AUTOMATION_READ.key, argMode = PluginBridgeArgMode.NONE,
                    handler = PluginBridge { json.encodeToString(ListSerializer(PluginAutomationTaskDto.serializer()), checkNotNull(api).listAutomations()) }),
                PluginBridgeMethod("get", "__mio_auto_get", PluginPermission.AUTOMATION_READ.key, argMode = PluginBridgeArgMode.STRING_ARGS,
                    handler = PluginBridge { args ->
                        val id = PluginBridgeCodec.requireArg(args, 0, "mio.automation.get", "id")
                        json.encodeToString(PluginAutomationTaskDto.serializer().nullable, checkNotNull(api).getAutomation(id))
                    }),
                PluginBridgeMethod("upsert", "__mio_auto_upsert", PluginPermission.AUTOMATION_WRITE.key, argMode = PluginBridgeArgMode.JSON_OBJECT,
                    handler = PluginBridge { args ->
                        val t = PluginBridgeCodec.decodeRequired<PluginAutomationTaskDto>(args.getOrNull(0), "mio.automation.upsert")
                        json.encodeToString(PluginAutomationTaskDto.serializer(), checkNotNull(api).upsertAutomation(t))
                    }),
                PluginBridgeMethod("delete", "__mio_auto_delete", PluginPermission.AUTOMATION_WRITE.key,
                    argMode = PluginBridgeArgMode.STRING_ARGS, returnMode = PluginBridgeReturnMode.BOOLEAN,
                    handler = PluginBridge { args ->
                        val id = PluginBridgeCodec.requireArg(args, 0, "mio.automation.delete", "id")
                        if (checkNotNull(api).deleteAutomation(id)) "true" else "false"
                    }),
                PluginBridgeMethod("trigger", "__mio_auto_trigger", PluginPermission.AUTOMATION_WRITE.key,
                    argMode = PluginBridgeArgMode.STRING_ARGS, returnMode = PluginBridgeReturnMode.RAW,
                    handler = PluginBridge { args ->
                        val taskId = PluginBridgeCodec.requireArg(args, 0, "mio.automation.trigger", "taskId")
                        val sid = PluginBridgeCodec.requireArg(args, 1, "mio.automation.trigger", "sessionId")
                        checkNotNull(api).triggerAutomation(taskId, sid)
                    }),
            ),
        ),
        PluginBridgeGroup(
            namespace = "skills",
            methods = listOf(
                PluginBridgeMethod("list", "__mio_skills_list", PluginPermission.SKILLS_READ.key, argMode = PluginBridgeArgMode.NONE,
                    handler = PluginBridge { json.encodeToString(ListSerializer(PluginSkillSummaryDto.serializer()), checkNotNull(api).listSkills()) }),
                PluginBridgeMethod("read", "__mio_skills_read", PluginPermission.SKILLS_READ.key, argMode = PluginBridgeArgMode.STRING_ARGS,
                    handler = PluginBridge { args ->
                        val name = PluginBridgeCodec.requireArg(args, 0, "mio.skills.read", "name")
                        val path = args.getOrNull(1)?.trim().orEmpty().ifEmpty { "SKILL.md" }
                        json.encodeToString(String.serializer().nullable, checkNotNull(api).readSkill(name, path))
                    }),
                PluginBridgeMethod(
                    method = "write",
                    bridgeName = "__mio_skills_write",
                    permission = PluginPermission.SKILLS_WRITE.key,
                    customJs = { b ->
                        """async (name, content, path) => (await __mio_call("$b", [JSON.stringify({ name: String(name ?? ""), path: path ? String(path) : "SKILL.md", content: String(content ?? "") })])) === "true""""
                    },
                    handler = PluginBridge { args ->
                        val input = PluginBridgeCodec.decodeRequired<SkillWriteArgs>(args.getOrNull(0), "mio.skills.write")
                        if (checkNotNull(api).writeSkill(input.name, input.path, input.content)) "true" else "false"
                    },
                ),
                PluginBridgeMethod("delete", "__mio_skills_delete", PluginPermission.SKILLS_WRITE.key,
                    argMode = PluginBridgeArgMode.STRING_ARGS, returnMode = PluginBridgeReturnMode.BOOLEAN,
                    handler = PluginBridge { args ->
                        val name = PluginBridgeCodec.requireArg(args, 0, "mio.skills.delete", "name")
                        if (checkNotNull(api).deleteSkill(name)) "true" else "false"
                    }),
            ),
        ),
        PluginBridgeGroup(
            namespace = "sessions",
            methods = listOf(
                PluginBridgeMethod("fork", "__mio_sessions_fork", PluginPermission.SESSIONS_FORK.key, argMode = PluginBridgeArgMode.STRING_ARGS,
                    handler = PluginBridge { args ->
                        val sid = PluginBridgeCodec.requireArg(args, 0, "mio.sessions.fork", "sessionId")
                        json.encodeToString(PluginSessionSummary.serializer().nullable, checkNotNull(api).forkSession(sid))
                    }),
            ),
        ),
    )

    fun forPlugin(manifest: PluginManifest, api: PluginWorkspaceApi?): Map<String, PluginBridge> =
        if (api == null) emptyMap() else groupsFor(api).toBridges(manifest.permissions)

    val MIO_WORKSPACE_PREAMBLE: String = groupsFor(null).generateJsPreamble()
}

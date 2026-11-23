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
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.builtins.nullable
import kotlinx.serialization.builtins.serializer
import kotlinx.serialization.json.Json

// Batch B 权限门控桥（workenv / flows / automation / skills / sessions.fork）。
internal object PluginWorkspaceBridges {
    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }

    @Serializable
    private data class WorkEnvWriteArgs(val envId: String, val path: String, val content: String = "")

    @Serializable
    private data class SkillWriteArgs(val name: String, val path: String = "SKILL.md", val content: String = "")

    fun forPlugin(manifest: PluginManifest, api: PluginWorkspaceApi?): Map<String, PluginBridge> {
        if (api == null) return emptyMap()
        val perms = manifest.permissions.toSet()
        return buildMap {
            if (PluginPermission.WORKENV_READ.key in perms) {
                put("__mio_workenv_list", PluginBridge {
                    json.encodeToString(ListSerializer(PluginWorkEnvSummary.serializer()), runBlocking { api.listWorkEnvs() })
                })
                put("__mio_workenv_files", PluginBridge { args ->
                    val envId = req(args, 0, "mio.workenv.listFiles", "envId")
                    val rel = args.getOrNull(1).orEmpty()
                    json.encodeToString(ListSerializer(PluginWorkEnvFileEntryDto.serializer()).nullable, runBlocking { api.listWorkEnvFiles(envId, rel) })
                })
                put("__mio_workenv_read", PluginBridge { args ->
                    val envId = req(args, 0, "mio.workenv.readText", "envId")
                    val path = req(args, 1, "mio.workenv.readText", "path")
                    json.encodeToString(PluginWorkEnvFileTextDto.serializer().nullable, runBlocking { api.readWorkEnvText(envId, path) })
                })
            }
            if (PluginPermission.WORKENV_WRITE.key in perms) {
                put("__mio_workenv_create", PluginBridge { args ->
                    val name = req(args, 0, "mio.workenv.create", "name")
                    json.encodeToString(PluginWorkEnvSummary.serializer(), runBlocking { api.createWorkEnv(name) })
                })
                put("__mio_workenv_write", PluginBridge { args ->
                    val input = decodeReq<WorkEnvWriteArgs>(args.getOrNull(0), "mio.workenv.writeText")
                    if (runBlocking { api.writeWorkEnvText(input.envId, input.path, input.content) }) "true" else "false"
                })
                put("__mio_workenv_delete", PluginBridge { args ->
                    val envId = req(args, 0, "mio.workenv.deleteFile", "envId")
                    val path = req(args, 1, "mio.workenv.deleteFile", "path")
                    if (runBlocking { api.deleteWorkEnvFile(envId, path) }) "true" else "false"
                })
            }
            if (PluginPermission.FLOWS_READ.key in perms) {
                put("__mio_flows_list", PluginBridge {
                    json.encodeToString(ListSerializer(FlowGraph.serializer()), runBlocking { api.listFlows() })
                })
                put("__mio_flows_get", PluginBridge { args ->
                    val id = req(args, 0, "mio.flows.get", "id")
                    json.encodeToString(FlowGraph.serializer().nullable, runBlocking { api.getFlow(id) })
                })
                put("__mio_flows_executions", PluginBridge { args ->
                    val sid = req(args, 0, "mio.flows.executions", "sessionId")
                    json.encodeToString(ListSerializer(PluginFlowExecutionSummary.serializer()), runBlocking { api.listFlowExecutions(sid) })
                })
            }
            if (PluginPermission.FLOWS_WRITE.key in perms) {
                put("__mio_flows_upsert", PluginBridge { args ->
                    val g = decodeReq<FlowGraph>(args.getOrNull(0), "mio.flows.upsert")
                    json.encodeToString(FlowGraph.serializer(), runBlocking { api.saveFlow(g) })
                })
                put("__mio_flows_delete", PluginBridge { args ->
                    val id = req(args, 0, "mio.flows.delete", "id")
                    if (runBlocking { api.deleteFlow(id) }) "true" else "false"
                })
            }
            if (PluginPermission.AUTOMATION_READ.key in perms) {
                put("__mio_auto_list", PluginBridge {
                    json.encodeToString(ListSerializer(PluginAutomationTaskDto.serializer()), runBlocking { api.listAutomations() })
                })
                put("__mio_auto_get", PluginBridge { args ->
                    val id = req(args, 0, "mio.automation.get", "id")
                    json.encodeToString(PluginAutomationTaskDto.serializer().nullable, runBlocking { api.getAutomation(id) })
                })
            }
            if (PluginPermission.AUTOMATION_WRITE.key in perms) {
                put("__mio_auto_upsert", PluginBridge { args ->
                    val t = decodeReq<PluginAutomationTaskDto>(args.getOrNull(0), "mio.automation.upsert")
                    json.encodeToString(PluginAutomationTaskDto.serializer(), runBlocking { api.upsertAutomation(t) })
                })
                put("__mio_auto_delete", PluginBridge { args ->
                    val id = req(args, 0, "mio.automation.delete", "id")
                    if (runBlocking { api.deleteAutomation(id) }) "true" else "false"
                })
                put("__mio_auto_trigger", PluginBridge { args ->
                    val taskId = req(args, 0, "mio.automation.trigger", "taskId")
                    val sid = req(args, 1, "mio.automation.trigger", "sessionId")
                    runBlocking { api.triggerAutomation(taskId, sid) }
                })
            }
            if (PluginPermission.SKILLS_READ.key in perms) {
                put("__mio_skills_list", PluginBridge {
                    json.encodeToString(ListSerializer(PluginSkillSummaryDto.serializer()), runBlocking { api.listSkills() })
                })
                put("__mio_skills_read", PluginBridge { args ->
                    val name = req(args, 0, "mio.skills.read", "name")
                    val path = args.getOrNull(1)?.trim().orEmpty().ifEmpty { "SKILL.md" }
                    json.encodeToString(String.serializer().nullable, runBlocking { api.readSkill(name, path) })
                })
            }
            if (PluginPermission.SKILLS_WRITE.key in perms) {
                put("__mio_skills_write", PluginBridge { args ->
                    val input = decodeReq<SkillWriteArgs>(args.getOrNull(0), "mio.skills.write")
                    if (runBlocking { api.writeSkill(input.name, input.path, input.content) }) "true" else "false"
                })
                put("__mio_skills_delete", PluginBridge { args ->
                    val name = req(args, 0, "mio.skills.delete", "name")
                    if (runBlocking { api.deleteSkill(name) }) "true" else "false"
                })
            }
            if (PluginPermission.SESSIONS_FORK.key in perms) {
                put("__mio_sessions_fork", PluginBridge { args ->
                    val sid = req(args, 0, "mio.sessions.fork", "sessionId")
                    json.encodeToString(PluginSessionSummary.serializer().nullable, runBlocking { api.forkSession(sid) })
                })
            }
        }
    }

    private fun req(args: List<String>, index: Int, apiName: String, param: String): String =
        args.getOrNull(index).orEmpty().trim().ifBlank { throw PluginException("$apiName 缺少参数 $param") }

    private inline fun <reified T> decodeReq(raw: String?, apiName: String): T {
        if (raw.isNullOrBlank() || raw == "undefined" || raw == "null") throw PluginException("$apiName 缺少必填对象参数")
        return runCatching { json.decodeFromString<T>(raw) }
            .getOrElse { throw PluginException("$apiName 参数非法：${it.message ?: "JSON 错误"}") }
    }

    val MIO_WORKSPACE_PREAMBLE: String = """
        (() => {
          const w = {};
          if (__mio_has("__mio_workenv_list")) {
            w.list = async () => JSON.parse(await __mio_call("__mio_workenv_list", []));
            w.listFiles = async (envId, path) => JSON.parse(await __mio_call("__mio_workenv_files", [String(envId ?? ""), String(path ?? "")]));
            w.readText = async (envId, path) => JSON.parse(await __mio_call("__mio_workenv_read", [String(envId ?? ""), String(path ?? "")]));
          }
          if (__mio_has("__mio_workenv_create")) {
            w.create = async (name) => JSON.parse(await __mio_call("__mio_workenv_create", [String(name ?? "")]));
            w.writeText = async (envId, path, content) => (await __mio_call("__mio_workenv_write", [JSON.stringify({ envId: String(envId ?? ""), path: String(path ?? ""), content: String(content ?? "") })])) === "true";
            w.deleteFile = async (envId, path) => (await __mio_call("__mio_workenv_delete", [String(envId ?? ""), String(path ?? "")])) === "true";
          }
          if (Object.keys(w).length > 0) mio.workenv = w;

          const f = {};
          if (__mio_has("__mio_flows_list")) {
            f.list = async () => JSON.parse(await __mio_call("__mio_flows_list", []));
            f.get = async (id) => JSON.parse(await __mio_call("__mio_flows_get", [String(id ?? "")]));
            f.executions = async (sid) => JSON.parse(await __mio_call("__mio_flows_executions", [String(sid ?? "")]));
          }
          if (__mio_has("__mio_flows_upsert")) {
            f.upsert = async (obj) => JSON.parse(await __mio_call("__mio_flows_upsert", [JSON.stringify(obj || {})]));
            f.delete = async (id) => (await __mio_call("__mio_flows_delete", [String(id ?? "")])) === "true";
          }
          if (Object.keys(f).length > 0) mio.flows = f;

          const au = {};
          if (__mio_has("__mio_auto_list")) {
            au.list = async () => JSON.parse(await __mio_call("__mio_auto_list", []));
            au.get = async (id) => JSON.parse(await __mio_call("__mio_auto_get", [String(id ?? "")]));
          }
          if (__mio_has("__mio_auto_upsert")) {
            au.upsert = async (obj) => JSON.parse(await __mio_call("__mio_auto_upsert", [JSON.stringify(obj || {})]));
            au.delete = async (id) => (await __mio_call("__mio_auto_delete", [String(id ?? "")])) === "true";
            au.trigger = async (taskId, sid) => await __mio_call("__mio_auto_trigger", [String(taskId ?? ""), String(sid ?? "")]);
          }
          if (Object.keys(au).length > 0) mio.automation = au;

          const sk = {};
          if (__mio_has("__mio_skills_list")) {
            sk.list = async () => JSON.parse(await __mio_call("__mio_skills_list", []));
            sk.read = async (name, path) => JSON.parse(await __mio_call("__mio_skills_read", [String(name ?? ""), path ? String(path) : "SKILL.md"]));
          }
          if (__mio_has("__mio_skills_write")) {
            sk.write = async (name, content, path) => (await __mio_call("__mio_skills_write", [JSON.stringify({ name: String(name ?? ""), path: path ? String(path) : "SKILL.md", content: String(content ?? "") })])) === "true";
            sk.delete = async (name) => (await __mio_call("__mio_skills_delete", [String(name ?? "")])) === "true";
          }
          if (Object.keys(sk).length > 0) mio.skills = sk;

          if (__mio_has("__mio_sessions_fork")) {
            if (!mio.sessions) mio.sessions = {};
            mio.sessions.fork = async (sid) => JSON.parse(await __mio_call("__mio_sessions_fork", [String(sid ?? "")]));
          }
        })();
    """.trimIndent()
}

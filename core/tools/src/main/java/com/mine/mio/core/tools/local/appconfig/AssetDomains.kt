package com.mine.mio.core.tools.local.appconfig

import com.mine.mio.core.domain.coroutines.runSuspendCatching
import com.mine.mio.core.domain.repository.KnowledgeBaseRepository
import com.mine.mio.core.domain.repository.WorkEnvRepository
import com.mine.mio.core.domain.tool.ToolCallContext
import com.mine.mio.core.model.KnowledgeBase
import com.mine.mio.core.model.ToolResultContent
import com.mine.mio.core.model.WorkEnv
import com.mine.mio.core.model.WorkEnvExtension
import java.util.UUID
import kotlinx.coroutines.flow.first
import kotlinx.serialization.json.JsonObject

private val ASSET_META_KEYS = setOf("domain", "id", "parent_id", "fields")

/** 知识库配置域：管理库名、嵌入/重排模型绑定及检索参数（topK/threshold/dimensions）。 */
internal class KnowledgeBaseDomainHandler(
    private val deps: AppConfigDeps,
    private val kbs: KnowledgeBaseRepository,
) : ConfigDomainHandler {
    override val domain = "knowledge_base"
    override val label = "知识库"
    override val summary = "管理知识库配置（名称、嵌入模型、重排模型、top_k、threshold、dimensions）。"
    override val supportedOps = setOf(ConfigOp.GET, ConfigOp.CREATE, ConfigOp.PATCH, ConfigOp.DELETE)
    override val fields = listOf(
        FieldSpec("name", "string", "知识库名称", requiredOnCreate = true),
        FieldSpec("embedding_model_id", "string", "嵌入模型 id（\"\" = 未绑定）", refDomain = "model"),
        FieldSpec("rerank_model_id", "string", "重排模型 id（\"\" = 未绑定）", refDomain = "model"),
        FieldSpec("top_k", "integer", "检索返回条数上限（≥1，默认 5）"),
        FieldSpec("threshold", "number", "相似度阈值 0..1（默认 0.5）"),
        FieldSpec("dimensions", "integer|null", "自定义向量维度（null = 模型默认）"),
    )

    private val allowedKeys = fields.map { it.name }.toSet()

    override suspend fun get(args: JsonObject, call: ToolCallContext): ToolResultContent {
        val id = args.strOrNull("id")
        if (id != null) {
            val kb = kbs.getById(id) ?: return errResult("知识库不存在（$id）。")
            return okResult(renderDetail(kb))
        }
        val all = kbs.knowledgeBases.first()
        if (all.isEmpty()) return okResult("当前没有知识库。")
        return okResult(
            "知识库 ${all.size} 个：\n" + all.joinToString("\n") { kb ->
                "· ${kb.id}｜${kb.name}｜embed=${kb.embeddingModelId.ifBlank { "未绑" }}" +
                    "｜rerank=${kb.rerankModelId.ifBlank { "未绑" }}｜topK=${kb.topK}｜threshold=${kb.threshold}"
            },
        )
    }

    override suspend fun create(args: JsonObject, call: ToolCallContext): ToolResultContent {
        val payload = args.fieldsPayload(ASSET_META_KEYS)
        validatePayloadKeys(payload, forCreate = true)?.let { return it }
        val name = payload.strOrNull("name") ?: return errResult("缺少 name（知识库名必填）。")
        val base = KnowledgeBase(
            id = UUID.randomUUID().toString(),
            name = name,
            createdAt = System.currentTimeMillis(),
        )
        val (applied, _) = applyPatch(base, payload)
        validateModels(applied)?.let { return errResult(it) }
        return runSuspendCatching { kbs.upsert(applied) }.fold(
            onSuccess = { okResult("✅ 已创建知识库 ${applied.id}（${applied.name}）。") },
            onFailure = { errResult("创建失败：${it.message}") },
        )
    }

    override suspend fun patch(args: JsonObject, call: ToolCallContext): ToolResultContent {
        val id = args.strOrNull("id") ?: return errResult("缺少知识库 id。")
        val old = kbs.getById(id) ?: return errResult("知识库不存在（$id）。")
        val payload = args.fieldsPayload(ASSET_META_KEYS)
        validatePayloadKeys(payload, forCreate = false)?.let { return it }
        val (next, changed) = applyPatch(old, payload)
        if (changed.isEmpty()) {
            return errResult("没有可应用的字段。合法字段：${allowedKeys.joinToString(", ")}")
        }
        validateModels(next)?.let { return errResult(it) }
        return runSuspendCatching { kbs.upsert(next) }.fold(
            onSuccess = {
                okResult("✅ 已更新知识库 ${next.id}（${next.name}）：${changed.joinToString(", ")}。")
            },
            onFailure = { errResult("写入失败：${it.message}") },
        )
    }

    override suspend fun delete(args: JsonObject, call: ToolCallContext): ToolResultContent {
        val id = args.strOrNull("id") ?: return errResult("缺少知识库 id。")
        if (kbs.getById(id) == null) return errResult("知识库不存在（$id）。")
        return runSuspendCatching { kbs.delete(id) }.fold(
            onSuccess = { okResult("✅ 已删除知识库 $id（其下文档与向量块已级联清理）。") },
            onFailure = { errResult("删除失败：${it.message}") },
        )
    }

    private fun applyPatch(base: KnowledgeBase, payload: JsonObject): Pair<KnowledgeBase, List<String>> {
        var next = base
        val changed = mutableListOf<String>()
        payload.strOrNull("name")?.let { next = next.copy(name = it); changed += "name" }
        payload.rawStrOrNull("embedding_model_id")?.let { next = next.copy(embeddingModelId = it.trim()); changed += "embedding_model_id" }
        payload.rawStrOrNull("rerank_model_id")?.let { next = next.copy(rerankModelId = it.trim()); changed += "rerank_model_id" }
        payload.intOrNull("top_k")?.let { next = next.copy(topK = it.coerceAtLeast(1)); changed += "top_k" }
        payload.floatOrNull("threshold")?.let { next = next.copy(threshold = it.coerceIn(0f, 1f)); changed += "threshold" }
        when {
            payload.isExplicitNull("dimensions") -> { next = next.copy(dimensions = null); changed += "dimensions" }
            payload.intOrNull("dimensions") != null -> {
                next = next.copy(dimensions = payload.intOrNull("dimensions")!!.coerceAtLeast(1)); changed += "dimensions"
            }
        }
        return next to changed
    }

    private suspend fun validateModels(kb: KnowledgeBase): String? {
        if (kb.embeddingModelId.isNotBlank() && deps.models.getById(kb.embeddingModelId) == null) {
            return "嵌入模型不存在（${kb.embeddingModelId}）。"
        }
        if (kb.rerankModelId.isNotBlank() && deps.models.getById(kb.rerankModelId) == null) {
            return "重排模型不存在（${kb.rerankModelId}）。"
        }
        return null
    }

    private fun renderDetail(kb: KnowledgeBase): String = buildString {
        appendLine("知识库 ${kb.id}｜${kb.name}")
        appendLine("· embedding_model_id: ${kb.embeddingModelId.ifBlank { "（未绑定）" }}")
        appendLine("· rerank_model_id: ${kb.rerankModelId.ifBlank { "（未绑定）" }}")
        appendLine("· top_k: ${kb.topK} · threshold: ${kb.threshold} · dimensions: ${kb.dimensions ?: "模型默认"}")
    }
}

/** 工作环境配置域：列表 / 详情（含拓展开关）/ 新建（普通或宿主机目录）/ 改名与拓展开关 / 删除。 */
internal class WorkEnvDomainHandler(private val workEnvs: WorkEnvRepository) : ConfigDomainHandler {
    override val domain = "workenv"
    override val label = "工作环境"
    override val summary = "管理工作环境资产（列表、新建普通或宿主机目录工作区、改名与删除）。"
    override val supportedOps = setOf(ConfigOp.GET, ConfigOp.CREATE, ConfigOp.PATCH, ConfigOp.DELETE)
    override val fields = listOf(
        FieldSpec("name", "string", "工作环境名称", requiredOnCreate = true),
        FieldSpec("host_path", "string", "仅新建宿主机工作区时提供：真实目录路径", writableOnPatch = false),
        FieldSpec("direct_access", "boolean", "仅新建宿主机工作区时有效：是否允许宿主机直通", writableOnPatch = false, modelProperty = "kind"),
        FieldSpec("ext_global", "boolean", "兼容旧字段（共享存储权限现统一由「设置 → 权限 → 所有文件访问」控制）", modelProperty = "global"),
        FieldSpec("ext_native_shell", "boolean", "兼容旧字段（原生 Shell 现默认常开，无需按工作环境单独开启）", modelProperty = "nativeShell"),
    )
    override val notes = listOf("容器 rootfs 下载请在「设置 → 工作环境」完成，Android 系统授权请在「设置 → 权限」完成。")

    override suspend fun get(args: JsonObject, call: ToolCallContext): ToolResultContent {
        val id = args.strOrNull("id")
        if (id != null) {
            val env = workEnvs.getById(id) ?: return errResult("工作环境不存在（$id）。")
            val ext = workEnvs.extension(id)
            return okResult(renderDetail(env, ext))
        }
        val all = workEnvs.workEnvs.first()
        if (all.isEmpty()) return okResult("当前没有工作环境。")
        return okResult(
            "工作环境 ${all.size} 个：\n" + all.joinToString("\n") { e ->
                "· ${e.id}｜${e.name}｜kind=${e.kind}" + if (e.hostPath.isNotBlank()) "｜host=${e.hostPath}" else ""
            },
        )
    }

    override suspend fun create(args: JsonObject, call: ToolCallContext): ToolResultContent {
        val payload = args.fieldsPayload(ASSET_META_KEYS)
        validatePayloadKeys(payload, forCreate = true)?.let { return it }
        val name = payload.strOrNull("name") ?: return errResult("缺少 name（工作环境名称必填）。")
        val hostPath = payload.strOrNull("host_path")
        val created = runSuspendCatching {
            if (hostPath != null) {
                workEnvs.createHost(name = name, hostPath = hostPath, directAccess = payload.boolOrNull("direct_access") ?: false)
            } else {
                workEnvs.create(name)
            }
        }.getOrElse { return errResult("创建失败：${it.message}") }
        val extGlobal = payload.boolOrNull("ext_global")
        val extNative = payload.boolOrNull("ext_native_shell")
        if (extGlobal != null || extNative != null) {
            val current = workEnvs.extension(created.id) ?: WorkEnvExtension()
            runSuspendCatching {
                workEnvs.setExtension(
                    created.id,
                    current.copy(
                        global = extGlobal ?: current.global,
                        nativeShell = extNative ?: current.nativeShell,
                    ),
                )
            }
        }
        return okResult("✅ 已创建工作环境 ${created.id}（${created.name}，kind=${created.kind}）。")
    }

    override suspend fun patch(args: JsonObject, call: ToolCallContext): ToolResultContent {
        val id = args.strOrNull("id") ?: return errResult("缺少工作环境 id。")
        workEnvs.getById(id) ?: return errResult("工作环境不存在（$id）。")
        val payload = args.fieldsPayload(ASSET_META_KEYS)
        validatePayloadKeys(payload, forCreate = false)?.let { return it }
        val writable = setOf("name", "ext_global", "ext_native_shell")
        val touched = mutableListOf<String>()
        val newName = payload.strOrNull("name")
        val extGlobal = payload.boolOrNull("ext_global")
        val extNative = payload.boolOrNull("ext_native_shell")
        if (newName == null && extGlobal == null && extNative == null) {
            return errResult("没有可应用的字段。合法字段：${writable.joinToString(", ")}")
        }
        return runSuspendCatching {
            if (newName != null) {
                workEnvs.rename(id, newName)
                touched += "name"
            }
            if (extGlobal != null || extNative != null) {
                val cur = workEnvs.extension(id) ?: WorkEnvExtension()
                workEnvs.setExtension(
                    id,
                    cur.copy(
                        global = extGlobal ?: cur.global,
                        nativeShell = extNative ?: cur.nativeShell,
                    ),
                )
                if (extGlobal != null) touched += "ext_global"
                if (extNative != null) touched += "ext_native_shell"
            }
        }.fold(
            onSuccess = {
                okResult("✅ 已更新工作环境 $id：${touched.joinToString(", ")}。")
            },
            onFailure = { errResult("写入失败：${it.message}") },
        )
    }

    override suspend fun delete(args: JsonObject, call: ToolCallContext): ToolResultContent {
        val id = args.strOrNull("id") ?: return errResult("缺少工作环境 id。")
        if (workEnvs.getById(id) == null) return errResult("工作环境不存在（$id）。")
        return runSuspendCatching { workEnvs.delete(id) }.fold(
            onSuccess = { okResult("✅ 已删除工作环境 $id（目录内文件已移除）。") },
            onFailure = { errResult("删除失败：${it.message}") },
        )
    }

    private fun renderDetail(env: WorkEnv, ext: WorkEnvExtension?): String = buildString {
        appendLine("工作环境 ${env.id}｜${env.name}")
        appendLine("· kind: ${env.kind} · host_path: ${env.hostPath.ifBlank { "（容器托管）" }}")
        if (ext != null) appendLine("· ext_global: ${ext.global} · ext_native_shell: ${ext.nativeShell}")
    }
}

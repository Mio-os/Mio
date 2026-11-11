package com.mine.minechat.core.workenv.tool

import com.mine.minechat.core.domain.tool.Tool
import com.mine.minechat.core.domain.tool.WORKENV_TOOL_ID
import com.mine.minechat.core.model.ToolDefinition
import com.mine.minechat.core.model.ToolResultContent
import com.mine.minechat.core.model.ToolSource
import com.mine.minechat.core.workenv.filecore.FileOps
import com.mine.minechat.core.workenv.filecore.PathGuard
import com.mine.minechat.core.workenv.filecore.RootResolver
import com.mine.minechat.core.workenv.filecore.WorkEnvFileException
import com.mine.minechat.core.workenv.filecore.WorkEnvLimits
import com.mine.minechat.core.workenv.tool.WorkEnvToolContext.Companion.err
import com.mine.minechat.core.workenv.tool.WorkEnvToolContext.Companion.fmtBytes
import com.mine.minechat.core.workenv.tool.WorkEnvToolContext.Companion.plain
import com.mine.minechat.core.workenv.tool.WorkEnvToolContext.Companion.str
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runInterruptible
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.add
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

// workenv_glob：按 glob 模式找文件（双轨引擎，尾注 engine）
class WorkEnvGlobTool(
    private val ctx: WorkEnvToolContext,
) : Tool {

    override val definition = ToolDefinition(
        name = TOOL_NAME,
        description = "按 glob 模式查找工作环境中的文件：模式不含斜杠 = 匹配文件名（任意深度），" +
            "含斜杠 = 匹配完整相对路径；支持双星（跨层级）、单星（层内）、问号（单字符），" +
            "不支持花括号多选。最多返回 ${WorkEnvLimits.LIST_MAX_ENTRIES} 条。",
        inputSchema = buildJsonObject {
            put("type", "object")
            put(
                "properties",
                buildJsonObject {
                    put("pattern", prop("glob 模式，如 *.md；含斜杠则匹配完整相对路径"))
                    put("path", prop("起始目录（相对工作区根），省略 = 根目录"))
                },
            )
            put("required", buildJsonArray { add("pattern") })
        },
        source = ToolSource.LOCAL,
        group = WORKENV_TOOL_ID,
    )

    override suspend fun invoke(arguments: JsonObject, call: com.mine.minechat.core.domain.tool.ToolCallContext): ToolResultContent = withContext(Dispatchers.IO) {
        ctx.run {
            when (val root = ctx.resolveRoot(call.sessionId)) {
                is WorkEnvToolContext.Root.Err -> root.content
                is WorkEnvToolContext.Root.Ok -> {
                    val pattern = str(arguments, "pattern") ?: return@run err("缺少模式参数 pattern。")
                    val resolved = ctx.resolvePath(root, str(arguments, "path").orEmpty())
                    val startRel = normalizedStart(resolved)
                    val outcome = runInterruptible { ctx.engine.search.glob(resolved.root, startRel, pattern) }
                    if (outcome.entries.isEmpty()) return@run plain("没有匹配的文件（engine=${outcome.engine}）")
                    val entries = outcome.entries.map { RootResolver.prefix(it, resolved) }
                    val lines = entries.map { entry ->
                        if (entry.isDirectory) {
                            "${entry.relPath}/"
                        } else {
                            "${entry.relPath} (${fmtBytes(entry.sizeBytes)})"
                        }
                    }
                    val cap = outcome.entries.size >= WorkEnvLimits.LIST_MAX_ENTRIES
                    plain(
                        "匹配 ${outcome.entries.size} 条（engine=${outcome.engine}）" +
                            (if (cap) "，已达上限可能截断" else "") + "\n" + lines.joinToString("\n"),
                    )
                }
            }
        }
    }

    companion object {
        const val TOOL_NAME = "workenv_glob"
    }
}

// workenv_grep：正则搜内容（双轨引擎，`路径:行号: 内容` + 尾注 engine）
class WorkEnvGrepTool(
    private val ctx: WorkEnvToolContext,
) : Tool {

    override val definition = ToolDefinition(
        name = TOOL_NAME,
        description = "按正则搜索工作环境文件内容：返回「路径:行号: 行内容」，最多 " +
            "${WorkEnvLimits.SEARCH_MAX_RESULTS} 条；自动跳过二进制与超大文件，超长行截断。" +
            "glob 参数可限定文件范围，ignore_case 忽略大小写。",
        inputSchema = buildJsonObject {
            put("type", "object")
            put(
                "properties",
                buildJsonObject {
                    put("pattern", prop("正则表达式（Rust/Java 通用子集，避免 lookaround）"))
                    put("path", prop("起始目录（相对工作区根），省略 = 根目录"))
                    put("glob", prop("文件过滤 glob，如 *.kt；省略 = 全部文件"))
                    put("ignore_case", prop("忽略大小写，缺省 false", type = "boolean"))
                },
            )
            put("required", buildJsonArray { add("pattern") })
        },
        source = ToolSource.LOCAL,
        group = WORKENV_TOOL_ID,
    )

    override suspend fun invoke(arguments: JsonObject, call: com.mine.minechat.core.domain.tool.ToolCallContext): ToolResultContent = withContext(Dispatchers.IO) {
        ctx.run {
            when (val root = ctx.resolveRoot(call.sessionId)) {
                is WorkEnvToolContext.Root.Err -> root.content
                is WorkEnvToolContext.Root.Ok -> {
                    val pattern = str(arguments, "pattern") ?: return@run err("缺少模式参数 pattern。")
                    val resolved = ctx.resolvePath(root, str(arguments, "path").orEmpty())
                    val startRel = normalizedStart(resolved)
                    // 阻塞叶子包 runInterruptible（rg 进程链）：取消 → 线程中断 → rg 被杀上抛，不再跑完
                    val outcome = runInterruptible {
                        ctx.engine.search.grep(
                            root = resolved.root,
                            startRel = startRel,
                            pattern = pattern,
                            ignoreCase = WorkEnvToolContext.bool(arguments, "ignore_case"),
                            globPattern = str(arguments, "glob"),
                            maxResults = WorkEnvLimits.SEARCH_MAX_RESULTS,
                        )
                    }
                    if (outcome.hits.isEmpty()) return@run plain("没有匹配（engine=${outcome.engine}）")
                    val lines = outcome.hits.map { RootResolver.prefix(it, resolved) }
                        .map { "${it.relPath}:${it.lineNumber}: ${it.text}" }
                    val head = "命中 ${outcome.hits.size} 条（engine=${outcome.engine}）" +
                        if (outcome.truncated) "，已达上限 ${WorkEnvLimits.SEARCH_MAX_RESULTS} 截断" else ""
                    plain(head + "\n" + lines.joinToString("\n"))
                }
            }
        }
    }

    companion object {
        const val TOOL_NAME = "workenv_grep"
    }
}

// schema 属性简写
private fun prop(description: String, type: String = "string") = buildJsonObject {
    put("type", type)
    put("description", description)
}

// 起始目录参数归一：空 = null（根）；校验后转根内相对路径
private fun normalizedStart(resolved: RootResolver.Resolved): String? {
    if (resolved.rel.isBlank()) return null
    val dir = FileOps.resolveOrThrow(resolved.root, resolved.rel)
    if (!dir.exists()) throw WorkEnvFileException("路径不存在: ${resolved.rel}")
    if (!dir.isDirectory) throw WorkEnvFileException("不是目录: ${resolved.rel}")
    return PathGuard.relativeTo(resolved.root, dir).takeIf { it.isNotEmpty() }
}

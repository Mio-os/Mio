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
import com.mine.minechat.core.workenv.tool.WorkEnvToolContext.Companion.bool
import com.mine.minechat.core.workenv.tool.WorkEnvToolContext.Companion.err
import com.mine.minechat.core.workenv.tool.WorkEnvToolContext.Companion.fmtBytes
import com.mine.minechat.core.workenv.tool.WorkEnvToolContext.Companion.int
import com.mine.minechat.core.workenv.tool.WorkEnvToolContext.Companion.plain
import com.mine.minechat.core.workenv.tool.WorkEnvToolContext.Companion.str
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runInterruptible
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.add
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put

// workenv_glob：按 glob 模式找文件（双轨引擎，尾注 engine）
class WorkEnvGlobTool(
    private val ctx: WorkEnvToolContext,
) : Tool {

    override val definition = ToolDefinition(
        name = TOOL_NAME,
        access = com.mine.minechat.core.model.ToolAccess.READ,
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
            when (val root = ctx.resolveRoot(call)) {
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

// workenv_grep：正则搜内容（双轨引擎，尾注 engine）；output_mode 三模式 + 上下文行 + 分页
class WorkEnvGrepTool(
    private val ctx: WorkEnvToolContext,
) : Tool {

    override val definition = ToolDefinition(
        name = TOOL_NAME,
        access = com.mine.minechat.core.model.ToolAccess.READ,
        description = "按正则搜索工作环境文件内容。output_mode：content（缺省）=「路径:行号: 行内容」；" +
            "files_with_matches = 去重文件路径清单；count = 每文件命中数（路径: N）。" +
            "context / context_before / context_after 给命中行附上下文（仅 content 模式）；" +
            "head_limit 限单次返回条数（缺省 ${WorkEnvLimits.SEARCH_MAX_RESULTS}），" +
            "offset 跳过前 N 条翻页（offset+head_limit 至多探到 ${WorkEnvLimits.SEARCH_HARD_CAP} 条）。" +
            "自动跳过二进制与超大文件，超长行截断；glob 参数可限定文件范围，ignore_case 忽略大小写。",
        inputSchema = buildJsonObject {
            put("type", "object")
            put(
                "properties",
                buildJsonObject {
                    put("pattern", prop("正则表达式（Rust/Java 通用子集，避免 lookaround）"))
                    put("path", prop("起始目录（相对工作区根），省略 = 根目录"))
                    put("glob", prop("文件过滤 glob，如 *.kt；省略 = 全部文件"))
                    put("ignore_case", prop("忽略大小写，缺省 false", type = "boolean"))
                    put(
                        "output_mode",
                        buildJsonObject {
                            put("type", "string")
                            put("enum", buildJsonArray { add("content"); add("files_with_matches"); add("count") })
                            put("description", "输出模式，缺省 content")
                        },
                    )
                    put("context_before", prop("命中行前附 N 行上下文（仅 content），缺省 0", type = "integer"))
                    put("context_after", prop("命中行后附 N 行上下文（仅 content），缺省 0", type = "integer"))
                    put("context", prop("前后各附 N 行上下文（等价同时设 context_before/context_after）", type = "integer"))
                    put("show_line_numbers", prop("行内容前带行号，缺省 true", type = "boolean"))
                    put("head_limit", prop("单次返回条数上限，缺省 ${WorkEnvLimits.SEARCH_MAX_RESULTS}", type = "integer"))
                    put("offset", prop("跳过前 N 条再返回（翻页），缺省 0", type = "integer"))
                },
            )
            put("required", buildJsonArray { add("pattern") })
        },
        source = ToolSource.LOCAL,
        group = WORKENV_TOOL_ID,
    )

    override suspend fun invoke(arguments: JsonObject, call: com.mine.minechat.core.domain.tool.ToolCallContext): ToolResultContent = withContext(Dispatchers.IO) {
        ctx.run {
            when (val root = ctx.resolveRoot(call)) {
                is WorkEnvToolContext.Root.Err -> root.content
                is WorkEnvToolContext.Root.Ok -> {
                    val pattern = str(arguments, "pattern") ?: return@run err("缺少模式参数 pattern。")
                    val rawMode = str(arguments, "output_mode")
                    val mode = when {
                        rawMode == null -> MODE_CONTENT
                        rawMode in OUTPUT_MODES -> rawMode
                        else -> return@run err("output_mode 只认 content / files_with_matches / count。")
                    }
                    val resolved = ctx.resolvePath(root, str(arguments, "path").orEmpty())
                    val startRel = normalizedStart(resolved)
                    val headLimit = int(arguments, "head_limit")?.coerceIn(1, WorkEnvLimits.SEARCH_HARD_CAP)
                        ?: WorkEnvLimits.SEARCH_MAX_RESULTS
                    val resultOffset = int(arguments, "offset")?.coerceIn(0, WorkEnvLimits.SEARCH_HARD_CAP) ?: 0
                    val context = int(arguments, "context")?.coerceAtLeast(0) ?: 0
                    val before = maxOf(int(arguments, "context_before")?.coerceAtLeast(0) ?: 0, context)
                    val after = maxOf(int(arguments, "context_after")?.coerceAtLeast(0) ?: 0, context)
                    val showNumbers = arguments["show_line_numbers"]?.jsonPrimitive?.booleanOrNull ?: true
                    // 引擎扫描上限 = 本页探测范围（护机硬顶收口）
                    val scan = (resultOffset + headLimit).coerceAtMost(WorkEnvLimits.SEARCH_HARD_CAP)
                    // 阻塞叶子包 runInterruptible（rg 进程链）：取消 → 线程中断 → rg 被杀上抛，不再跑完
                    val outcome = runInterruptible {
                        ctx.engine.search.grep(
                            root = resolved.root,
                            startRel = startRel,
                            pattern = pattern,
                            ignoreCase = bool(arguments, "ignore_case"),
                            globPattern = str(arguments, "glob"),
                            maxResults = scan,
                        )
                    }
                    render(outcome, resolved, mode, resultOffset, headLimit, before, after, showNumbers)
                }
            }
        }
    }

    // 结果渲染：三模式共用「头行 + 条目」形；空结果/翻页越界各自可读
    private fun render(
        outcome: com.mine.minechat.core.workenv.probe.GrepOutcome,
        resolved: RootResolver.Resolved,
        mode: String,
        offset: Int,
        headLimit: Int,
        before: Int,
        after: Int,
        showNumbers: Boolean,
    ): ToolResultContent {
        val hits = outcome.hits
        if (hits.isEmpty()) return plain("没有匹配（engine=${outcome.engine}）")
        // 根前缀回填（workspace 空、ext/、skills/）
        val prefix = when {
            resolved.skills -> "${RootResolver.SKILLS_PREFIX}/"
            resolved.external -> "${RootResolver.EXT_PREFIX}/"
            else -> ""
        }
        // 全量条目（content = 命中行；files/count = 聚合后的文件条目）
        val all: List<String> = when (mode) {
            MODE_CONTENT -> GrepPages.contextLines(hits, resolved.root, before, after, showNumbers, prefix)
            MODE_FILES -> GrepPages.fileLines(hits, prefix)
            else -> GrepPages.countLines(hits, prefix)
        }
        val page = GrepPages.page(all, offset, headLimit)
        if (page.isEmpty()) {
            return plain("offset=$offset 超出范围（共 ${all.size} 条，engine=${outcome.engine}）")
        }
        val unit = when (mode) {
            MODE_CONTENT -> "条"; else -> "个文件"
        }
        val head = buildString {
            append("共 ${all.size} $unit（engine=${outcome.engine}）")
            if (outcome.truncated) append("，扫描达上限 ${WorkEnvLimits.SEARCH_HARD_CAP} 截断")
            append("，返回第 ${offset + 1}–${offset + page.size} $unit")
            if (GrepPages.hasMore(all.size, offset, page.size, outcome.truncated)) {
                append("，更多可用 offset=${offset + page.size} 翻页")
            }
        }
        return plain(head + "\n" + page.joinToString("\n"))
    }

    companion object {
        const val TOOL_NAME = "workenv_grep"
        const val MODE_CONTENT = "content"
        const val MODE_FILES = "files_with_matches"
        const val MODE_COUNT = "count"
        private val OUTPUT_MODES = setOf(MODE_CONTENT, MODE_FILES, MODE_COUNT)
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

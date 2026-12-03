package com.mine.mio.core.workenv.tool

import com.mine.mio.core.domain.tool.Tool
import com.mine.mio.core.domain.tool.WORKENV_TOOL_ID
import com.mine.mio.core.model.ToolDefinition
import com.mine.mio.core.model.ToolResultContent
import com.mine.mio.core.model.ToolSource
import com.mine.mio.core.workenv.env.PrivilegedFileBridge
import com.mine.mio.core.workenv.env.PrivilegedFileOps
import com.mine.mio.core.workenv.env.ResolvedPath
import com.mine.mio.core.workenv.filecore.FileOps
import com.mine.mio.core.workenv.filecore.PathGuard
import com.mine.mio.core.workenv.filecore.SkippedLargeFile
import com.mine.mio.core.workenv.filecore.WorkEnvFileException
import com.mine.mio.core.workenv.filecore.WorkEnvLimits
import com.mine.mio.core.workenv.probe.GrepMode
import com.mine.mio.core.workenv.probe.GrepOptions
import com.mine.mio.core.workenv.probe.GrepOutcome
import com.mine.mio.core.workenv.tool.WorkEnvToolContext.Companion.bool
import com.mine.mio.core.workenv.tool.WorkEnvToolContext.Companion.err
import com.mine.mio.core.workenv.tool.WorkEnvToolContext.Companion.fmtBytes
import com.mine.mio.core.workenv.tool.WorkEnvToolContext.Companion.int
import com.mine.mio.core.workenv.tool.WorkEnvToolContext.Companion.plain
import com.mine.mio.core.workenv.tool.WorkEnvToolContext.Companion.str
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

// workenv_glob：按 glob 模式找文件（双轨引擎，默认遵循 .gitignore 且跳过 .git，按修改时间倒序返回）
class WorkEnvGlobTool(
    private val ctx: WorkEnvToolContext,
) : Tool {

    override val definition = ToolDefinition(
        name = TOOL_NAME,
        access = com.mine.mio.core.model.ToolAccess.READ,
        description = "按 glob 模式查找工作环境中的文件（按修改时间倒序，默认遵循 .gitignore 且跳过 .git）：" +
            "模式不含斜杠 = 匹配文件名（任意深度），含斜杠 = 匹配完整相对路径；支持 **、*、? 与 {a,b} 花括号多选。" +
            "单页默认 ${WorkEnvLimits.LIST_MAX_ENTRIES} 条，支持 offset/head_limit 翻页（硬上限 ${WorkEnvLimits.GLOB_HARD_CAP} 条）。",
        inputSchema = buildJsonObject {
            put("type", "object")
            put(
                "properties",
                buildJsonObject {
                    put("pattern", prop("glob 模式，如 *.md、*.{kt,java}；含斜杠则匹配完整相对路径"))
                    put("path", prop("起始目录（相对会话工作目录），省略 = 当前工作目录"))
                    put("hidden", prop("是否包含隐藏文件/目录（默认 false，始终跳过 .git）", type = "boolean"))
                    put("no_ignore", prop("是否忽略 .gitignore 规则（默认 false，始终跳过 .git）", type = "boolean"))
                    put("head_limit", prop("单次返回条数上限，缺省 ${WorkEnvLimits.LIST_MAX_ENTRIES}", type = "integer"))
                    put("offset", prop("跳过前 N 条再返回（翻页），缺省 0", type = "integer"))
                },
            )
            put("required", buildJsonArray { add("pattern") })
        },
        source = ToolSource.LOCAL,
        group = WORKENV_TOOL_ID,
    )

    override suspend fun invoke(arguments: JsonObject, call: com.mine.mio.core.domain.tool.ToolCallContext): ToolResultContent = withContext(Dispatchers.IO) {
        ctx.run {
            when (val root = ctx.resolveRoot(call)) {
                is WorkEnvToolContext.Root.Err -> root.content
                is WorkEnvToolContext.Root.Ok -> {
                    val pattern = str(arguments, "pattern") ?: return@run err("缺少模式参数 pattern。")
                    val resolved = ctx.resolvePath(root, str(arguments, "path").orEmpty())
                    val startRel = normalizedStartDir(resolved, ctx.engine.privilegedFileBridge)
                    val includeHidden = bool(arguments, "hidden")
                    val noIgnore = bool(arguments, "no_ignore")
                    val headLimit = int(arguments, "head_limit")?.coerceIn(1, WorkEnvLimits.GLOB_HARD_CAP)
                        ?: WorkEnvLimits.LIST_MAX_ENTRIES
                    val resultOffset = int(arguments, "offset")?.coerceIn(0, WorkEnvLimits.GLOB_HARD_CAP) ?: 0
                    val outcome = runInterruptible {
                        ctx.engine.search.glob(
                            root = resolved.root,
                            startRel = startRel,
                            pattern = pattern,
                            maxEntries = WorkEnvLimits.GLOB_HARD_CAP,
                            includeHidden = includeHidden,
                            noIgnore = noIgnore,
                        )
                    }
                    if (outcome.entries.isEmpty()) return@run plain("没有匹配的文件（engine=${outcome.engine}）")
                    val entries = outcome.entries.map { root.paths.prefix(it, resolved) }
                    val page = GrepPages.page(entries, resultOffset, headLimit)
                    if (page.isEmpty()) {
                        return@run plain("offset=$resultOffset 超出匹配范围（共 ${entries.size} 条，engine=${outcome.engine}）")
                    }
                    val lines = page.map { entry ->
                        if (entry.isDirectory) "${entry.relPath}/" else "${entry.relPath} (${fmtBytes(entry.sizeBytes)})"
                    }
                    val head = buildString {
                        if (outcome.truncated) {
                            append("返回第 ${resultOffset + 1}–${resultOffset + page.size} 条（匹配文件超过 ${WorkEnvLimits.GLOB_HARD_CAP} 上限已截断，engine=${outcome.engine}）")
                        } else if (resultOffset == 0 && page.size == entries.size) {
                            append("匹配 ${entries.size} 条（engine=${outcome.engine}）")
                        } else {
                            append("共 ${entries.size} 条（engine=${outcome.engine}），返回第 ${resultOffset + 1}–${resultOffset + page.size} 条")
                        }
                        if (resultOffset + page.size < entries.size) {
                            append("，更多可用 offset=${resultOffset + page.size} 翻页")
                        }
                    }
                    plain(head + "\n" + lines.joinToString("\n"))
                }
            }
        }
    }

    companion object {
        const val TOOL_NAME = "workenv_glob"
    }
}

// workenv_grep：正则搜内容（双轨引擎，尾注 engine）；三模式原生语义 + 单文件/目录 + multiline/type/ignore 控制 + 大文件显式告警
class WorkEnvGrepTool(
    private val ctx: WorkEnvToolContext,
) : Tool {

    override val definition = ToolDefinition(
        name = TOOL_NAME,
        access = com.mine.mio.core.model.ToolAccess.READ,
        description = "按正则搜索工作环境文件内容（默认遵循 .gitignore 且跳过 .git；自动跳过二进制，超 ${WorkEnvLimits.GREP_MAX_FILE_BYTES / (1024 * 1024)}MB 文件会显式告警绝不静默遗漏）。" +
            "支持单文件或目录 path、content / files_with_matches / count 三模式原生精确语义、multiline 跨行匹配、type/glob 过滤与分页。",
        inputSchema = buildJsonObject {
            put("type", "object")
            put(
                "properties",
                buildJsonObject {
                    put("pattern", prop("正则表达式（Rust/Java 通用子集，避免 lookaround）"))
                    put("path", prop("目标文件或目录路径（相对会话工作目录），省略 = 当前工作目录"))
                    put("glob", prop("文件过滤 glob，如 *.kt、*.{ts,tsx}；省略 = 全部文件"))
                    put("type", prop("按语言类型过滤（如 kt / java / ts / py / rust / json / md），省略 = 全部"))
                    put("ignore_case", prop("忽略大小写，缺省 false", type = "boolean"))
                    put("multiline", prop("跨行正则匹配（点号可匹配换行），缺省 false", type = "boolean"))
                    put("hidden", prop("是否包含隐藏文件，缺省 false（始终跳过 .git）", type = "boolean"))
                    put("no_ignore", prop("是否忽略 .gitignore 规则，缺省 false（始终跳过 .git）", type = "boolean"))
                    put(
                        "output_mode",
                        buildJsonObject {
                            put("type", "string")
                            put("enum", buildJsonArray { add("content"); add("files_with_matches"); add("count") })
                            put("description", "输出模式：content（命中行，缺省）/ files_with_matches（精确文件清单）/ count（每文件精确命中数）")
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

    override suspend fun invoke(arguments: JsonObject, call: com.mine.mio.core.domain.tool.ToolCallContext): ToolResultContent = withContext(Dispatchers.IO) {
        ctx.run {
            when (val root = ctx.resolveRoot(call)) {
                is WorkEnvToolContext.Root.Err -> root.content
                is WorkEnvToolContext.Root.Ok -> {
                    val pattern = str(arguments, "pattern") ?: return@run err("缺少模式参数 pattern。")
                    val rawMode = str(arguments, "output_mode")
                    val mode = when (rawMode) {
                        null, MODE_CONTENT -> GrepMode.CONTENT
                        MODE_FILES -> GrepMode.FILES_WITH_MATCHES
                        MODE_COUNT -> GrepMode.COUNT
                        else -> return@run err("output_mode 只认 content / files_with_matches / count。")
                    }
                    val resolved = ctx.resolvePath(root, str(arguments, "path").orEmpty())
                    val startRel = normalizedGrepStart(resolved, ctx.engine.privilegedFileBridge)
                    val headLimit = int(arguments, "head_limit")?.coerceIn(1, WorkEnvLimits.SEARCH_HARD_CAP)
                        ?: WorkEnvLimits.SEARCH_MAX_RESULTS
                    val resultOffset = int(arguments, "offset")?.coerceIn(0, WorkEnvLimits.SEARCH_HARD_CAP) ?: 0
                    val context = int(arguments, "context")?.coerceAtLeast(0) ?: 0
                    val before = maxOf(int(arguments, "context_before")?.coerceAtLeast(0) ?: 0, context)
                    val after = maxOf(int(arguments, "context_after")?.coerceAtLeast(0) ?: 0, context)
                    val showNumbers = arguments["show_line_numbers"]?.jsonPrimitive?.booleanOrNull ?: true
                    // files_with_matches / count 扫满硬上限以拿到真实文件总数再分页；content 按需扫至本页末端避免大日志浪费
                    val scan = when (mode) {
                        GrepMode.FILES_WITH_MATCHES, GrepMode.COUNT -> WorkEnvLimits.SEARCH_HARD_CAP
                        GrepMode.CONTENT -> (resultOffset + headLimit).coerceAtMost(WorkEnvLimits.SEARCH_HARD_CAP)
                    }
                    val options = GrepOptions(
                        ignoreCase = bool(arguments, "ignore_case"),
                        globPattern = str(arguments, "glob"),
                        mode = mode,
                        multiline = bool(arguments, "multiline"),
                        fileType = str(arguments, "type"),
                        includeHidden = bool(arguments, "hidden"),
                        noIgnore = bool(arguments, "no_ignore"),
                        maxResults = scan,
                    )
                    val outcome = runInterruptible {
                        ctx.engine.search.grep(
                            root = resolved.root,
                            startRel = startRel,
                            pattern = pattern,
                            options = options,
                        )
                    }
                    render(outcome, resolved, mode, resultOffset, headLimit, before, after, showNumbers)
                }
            }
        }
    }

    private fun render(
        outcome: GrepOutcome,
        resolved: ResolvedPath,
        mode: GrepMode,
        offset: Int,
        headLimit: Int,
        before: Int,
        after: Int,
        showNumbers: Boolean,
    ): ToolResultContent {
        val prefix = resolved.prefix
        val skippedNotice = formatSkippedLargeFiles(outcome.skippedLargeFiles, prefix)
        val all: List<String> = when (mode) {
            GrepMode.CONTENT -> GrepPages.contextLines(
                outcome.hits,
                resolved.root,
                before,
                after,
                showNumbers,
                prefix,
                ctx.engine.privilegedFileBridge,
            )
            GrepMode.FILES_WITH_MATCHES -> outcome.files.map { "$prefix$it" }
            GrepMode.COUNT -> outcome.counts.map { "$prefix${it.relPath}: ${it.count}" }
        }
        if (all.isEmpty()) {
            return if (skippedNotice != null) {
                plain("没有匹配（engine=${outcome.engine}）\n$skippedNotice")
            } else {
                plain("没有匹配（engine=${outcome.engine}）")
            }
        }
        val page = GrepPages.page(all, offset, headLimit)
        val unit = if (mode == GrepMode.CONTENT) "条" else "个文件"
        if (page.isEmpty()) {
            val base = if (outcome.truncated) {
                "offset=$offset 超出本次扫描硬上限（当前窗口已扫 ${all.size} $unit，engine=${outcome.engine}），请缩小 path/glob 范围"
            } else {
                "offset=$offset 超出命中总数（共 ${all.size} $unit，engine=${outcome.engine}）"
            }
            return plain(if (skippedNotice != null) "$base\n$skippedNotice" else base)
        }
        val head = buildString {
            if (outcome.truncated) {
                // 截断时绝不冒称「共 N」，只报本页区间与当前窗口说明
                append("返回第 ${offset + 1}–${offset + page.size} $unit（总数超过当前扫描窗口 ${all.size} $unit，已截断，engine=${outcome.engine}）")
            } else {
                append("共 ${all.size} $unit（engine=${outcome.engine}），返回第 ${offset + 1}–${offset + page.size} $unit")
            }
            val nextOffset = offset + page.size
            if (GrepPages.hasMore(all.size, offset, page.size, outcome.truncated)) {
                if (nextOffset < WorkEnvLimits.SEARCH_HARD_CAP) {
                    append("，更多可用 offset=$nextOffset 翻页")
                } else {
                    append("，已达单次扫描硬上限 ${WorkEnvLimits.SEARCH_HARD_CAP}，请缩小 path/glob 范围")
                }
            }
            if (skippedNotice != null) {
                append('\n').append(skippedNotice)
            }
        }
        return plain(head + "\n" + page.joinToString("\n"))
    }

    private fun formatSkippedLargeFiles(skipped: List<SkippedLargeFile>, prefix: String): String? {
        if (skipped.isEmpty()) return null
        val capLabel = fmtBytes(WorkEnvLimits.GREP_MAX_FILE_BYTES)
        val preview = skipped.take(5).joinToString("、") { "$prefix${it.relPath} (${fmtBytes(it.sizeBytes)})" }
        val more = if (skipped.size > 5) " 等共 ${skipped.size} 个文件" else ""
        return "⚠️ 以下文件超过单文件扫描上限（$capLabel）已跳过：$preview$more；如需检索请改用 workenv_shell。"
    }

    companion object {
        const val TOOL_NAME = "workenv_grep"
        const val MODE_CONTENT = "content"
        const val MODE_FILES = "files_with_matches"
        const val MODE_COUNT = "count"
    }
}

private fun prop(description: String, type: String = "string") = buildJsonObject {
    put("type", type)
    put("description", description)
}

private fun normalizedStartDir(resolved: ResolvedPath, bridge: PrivilegedFileBridge?): String? {
    if (resolved.rel.isBlank()) return null
    val dir = FileOps.resolveOrThrow(resolved.root, resolved.rel)
    val st = PrivilegedFileOps.stat(dir, bridge)
    if (!st.exists) throw WorkEnvFileException("路径不存在: ${resolved.rel}")
    if (!st.isDirectory) throw WorkEnvFileException("不是目录: ${resolved.rel}")
    return PathGuard.relativeTo(resolved.root, dir).takeIf { it.isNotEmpty() }
}

// grep 支持单文件或目录路径
private fun normalizedGrepStart(resolved: ResolvedPath, bridge: PrivilegedFileBridge?): String? {
    if (resolved.rel.isBlank()) return null
    val target = FileOps.resolveOrThrow(resolved.root, resolved.rel)
    val st = PrivilegedFileOps.stat(target, bridge)
    if (!st.exists) throw WorkEnvFileException("路径不存在: ${resolved.rel}")
    if (!st.isDirectory && !st.isFile) throw WorkEnvFileException("不支持的目标类型: ${resolved.rel}")
    return PathGuard.relativeTo(resolved.root, target).takeIf { it.isNotEmpty() }
}

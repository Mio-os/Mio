package com.mine.mio.core.tools.local.context

import com.mine.mio.core.domain.chat.ChainWindow
import com.mine.mio.core.domain.context.ContextCollapseSpan
import com.mine.mio.core.domain.context.ContextViewProjector
import com.mine.mio.core.domain.context.ContextViewState
import com.mine.mio.core.domain.context.ContextViewStore
import com.mine.mio.core.domain.repository.MessageRepository
import com.mine.mio.core.domain.repository.WorkEnvFileRepository
import com.mine.mio.core.domain.tool.CONTEXT_VIEW_TOOL_ID
import com.mine.mio.core.domain.tool.Tool
import com.mine.mio.core.domain.tool.ToolCallContext
import com.mine.mio.core.model.ToolAccess
import com.mine.mio.core.model.ToolApprovalPolicy
import com.mine.mio.core.model.ToolDefinition
import com.mine.mio.core.model.ToolExecutionMode
import com.mine.mio.core.model.ToolResultContent
import com.mine.mio.core.model.ToolSource
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject
import java.io.File
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.util.UUID

const val CONTEXT_VIEW_TOOL_GROUP = CONTEXT_VIEW_TOOL_ID

// 模型主动无损上下文视图操控工具（不篡改 Room 原始消息树，随时可还原）：
// 支持 list / hide / collapse / pin / restore / read_message。
class ContextManageTool(
    private val messages: MessageRepository,
    private val views: ContextViewStore,
) : Tool {

    override val definition = ToolDefinition(
        name = TOOL_NAME,
        description = "无损查看或操控当前会话上下文视图（不改聊天记录，随时可还原）：支持 list / hide / collapse / pin / restore / read_message（详见参数）。" +
            "若要把历史消息或代码块直接落盘到工作区文件，请用 context_export_file。",
        inputSchema = buildJsonObject {
            put("type", "object")
            putJsonObject("properties") {
                putJsonObject("action") {
                    put("type", "string")
                    putJsonArray("enum") {
                        add(JsonPrimitive("list"))
                        add(JsonPrimitive("hide"))
                        add(JsonPrimitive("collapse"))
                        add(JsonPrimitive("pin"))
                        add(JsonPrimitive("restore"))
                        add(JsonPrimitive("read_message"))
                    }
                    put("description", "操作类型：list | hide | collapse | pin | restore | read_message")
                }
                putJsonObject("message_ids") {
                    put("type", "array")
                    putJsonObject("items") { put("type", "string") }
                    put("description", "目标消息 ID 列表（hide/pin/restore 使用；restore 传空表示恢复全部）")
                }
                putJsonObject("message_id") {
                    put("type", "string")
                    put("description", "单条目标消息 ID（read_message 使用）")
                }
                putJsonObject("from_message_id") {
                    put("type", "string")
                    put("description", "折叠区间的起始消息 ID（collapse 必填）")
                }
                putJsonObject("to_message_id") {
                    put("type", "string")
                    put("description", "折叠区间的结束消息 ID（collapse 必填，含该条）")
                }
                putJsonObject("summary") {
                    put("type", "string")
                    put("description", "折叠段替换展示的摘要文本（collapse 必填）")
                }
                putJsonObject("block_index") {
                    put("type", "integer")
                    put("description", "可选（read_message）：仅读取第几个 Markdown 代码块（1-based）")
                }
                putJsonObject("start_line") {
                    put("type", "integer")
                    put("description", "可选（read_message）：起始行号（1-based）")
                }
                putJsonObject("end_line") {
                    put("type", "integer")
                    put("description", "可选（read_message）：结束行号（1-based，含）")
                }
            }
            putJsonArray("required") { add(JsonPrimitive("action")) }
        },
        source = ToolSource.LOCAL,
        group = CONTEXT_VIEW_TOOL_GROUP,
        approval = ToolApprovalPolicy.ALLOW,
        access = ToolAccess.READ,
        executionMode = ToolExecutionMode.EXCLUSIVE,
    )

    override suspend fun invoke(arguments: JsonObject, call: ToolCallContext): ToolResultContent {
        val sid = call.sessionId
        if (sid.isBlank()) return ToolResultContent("缺少会话 ID，无法操作上下文视图。", isError = true)
        val action = arguments.str("action")?.lowercase().orEmpty()
        return when (action) {
            "list" -> handleList(sid)
            "hide" -> handleHide(sid, arguments.strList("message_ids"))
            "collapse" -> handleCollapse(sid, arguments)
            "pin" -> handlePin(sid, arguments.strList("message_ids"))
            "restore" -> handleRestore(sid, arguments.strList("message_ids"))
            "read_message" -> handleRead(sid, arguments)
            else -> ToolResultContent("不支持的 action：$action。可选：list / hide / collapse / pin / restore / read_message。", isError = true)
        }
    }

    private suspend fun handleList(sessionId: String): ToolResultContent {
        val window = ChainWindow.promptWindow(messages.getTimeline(sessionId).messages)
        val view = views.get(sessionId)
        if (window.isEmpty()) return ToolResultContent("当前上下文窗口暂无消息。")
        val collapsedIds = resolveCollapsedIds(window, view)
        val text = buildString {
            appendLine("当前窗口共 ${window.size} 条消息（revision=${view.revision}，隐藏=${view.hiddenIds.size}，折叠段=${view.collapsedSpans.size}，钉选=${view.pinnedIds.size}）：")
            window.forEachIndexed { idx, msg ->
                val raw = ContextViewProjector.plainTextOf(msg)
                val blocks = ContextViewProjector.extractCodeBlocks(raw).size
                val status = when {
                    msg.id in view.pinnedIds -> "pinned"
                    msg.id in collapsedIds -> "collapsed"
                    msg.id in view.hiddenIds -> "hidden"
                    else -> "visible"
                }
                val preview = raw.replace('\n', ' ').trim().take(60)
                appendLine("${idx + 1}. id=${msg.id} | role=${msg.role.name} | chars=${raw.length} | code_blocks=$blocks | status=$status | $preview")
            }
        }.trimEnd()
        return ToolResultContent(text)
    }

    private suspend fun handleHide(sessionId: String, ids: List<String>): ToolResultContent {
        if (ids.isEmpty()) return ToolResultContent("请提供要隐藏的 message_ids。", isError = true)
        val next = views.update(sessionId) { cur ->
            val effective = ids.filterNot { it in cur.pinnedIds }
            cur.copy(hiddenIds = cur.hiddenIds + effective)
        }
        return ToolResultContent("已更新无损隐藏列表（当前隐藏 ${next.hiddenIds.size} 条，钉选消息自动豁免，revision=${next.revision}）。")
    }

    private suspend fun handleCollapse(sessionId: String, args: JsonObject): ToolResultContent {
        val fromId = args.str("from_message_id").orEmpty()
        val toId = args.str("to_message_id").orEmpty()
        val summary = args.str("summary").orEmpty().trim()
        if (fromId.isBlank() || toId.isBlank() || summary.isBlank()) {
            return ToolResultContent("collapse 需要提供 from_message_id、to_message_id 和 summary。", isError = true)
        }
        val window = ChainWindow.promptWindow(messages.getTimeline(sessionId).messages)
        val fromIdx = window.indexOfFirst { it.id == fromId }
        val toIdx = window.indexOfFirst { it.id == toId }
        if (fromIdx < 0 || toIdx < 0 || fromIdx > toIdx) {
            return ToolResultContent("折叠起止消息 ID 无效或顺序有误：$fromId .. $toId。", isError = true)
        }
        val span = ContextCollapseSpan(UUID.randomUUID().toString().take(8), fromId, toId, summary)
        val next = views.update(sessionId) { cur ->
            val filtered = cur.collapsedSpans.filterNot { it.fromMessageId == fromId && it.toMessageId == toId }
            cur.copy(collapsedSpans = filtered + span)
        }
        return ToolResultContent("已无损折叠 ${toIdx - fromIdx + 1} 条消息（$fromId..$toId，span=${span.id}，revision=${next.revision}）。")
    }

    private suspend fun handlePin(sessionId: String, ids: List<String>): ToolResultContent {
        if (ids.isEmpty()) return ToolResultContent("请提供要钉选的 message_ids。", isError = true)
        val next = views.update(sessionId) { cur ->
            cur.copy(
                pinnedIds = cur.pinnedIds + ids,
                hiddenIds = cur.hiddenIds - ids.toSet(),
            )
        }
        return ToolResultContent("已钉选保护 ${ids.size} 条消息（当前共钉选 ${next.pinnedIds.size} 条，自动压缩与隐藏将跳过它们）。")
    }

    private suspend fun handleRestore(sessionId: String, ids: List<String>): ToolResultContent {
        if (ids.isEmpty()) {
            views.clear(sessionId)
            return ToolResultContent("已清空当前会话全部无损上下文遮罩，全部消息恢复可见。")
        }
        val idSet = ids.toSet()
        val next = views.update(sessionId) { cur ->
            cur.copy(
                hiddenIds = cur.hiddenIds - idSet,
                collapsedSpans = cur.collapsedSpans.filterNot {
                    it.id in idSet || it.fromMessageId in idSet || it.toMessageId in idSet
                },
                pinnedIds = cur.pinnedIds - idSet,
            )
        }
        return ToolResultContent("已还原指定条目（剩余隐藏=${next.hiddenIds.size}，折叠段=${next.collapsedSpans.size}，钉选=${next.pinnedIds.size}）。")
    }

    private suspend fun handleRead(sessionId: String, args: JsonObject): ToolResultContent {
        val messageId = args.str("message_id").orEmpty()
        if (messageId.isBlank()) return ToolResultContent("read_message 需要提供 message_id。", isError = true)
        val msg = messages.getTimeline(sessionId).messages.firstOrNull { it.id == messageId }
            ?: return ToolResultContent("未找到消息：$messageId。", isError = true)
        val extracted = extractContent(ContextViewProjector.plainTextOf(msg), args)
            ?: return ToolResultContent("指定的代码块编号不存在。", isError = true)
        return ToolResultContent(extracted)
    }

    private fun resolveCollapsedIds(window: List<com.mine.mio.core.model.ChatMessage>, view: ContextViewState): Set<String> {
        val idxById = window.withIndex().associate { it.value.id to it.index }
        val result = hashSetOf<String>()
        view.collapsedSpans.forEach { span ->
            val s = idxById[span.fromMessageId] ?: return@forEach
            val e = idxById[span.toMessageId] ?: return@forEach
            if (s <= e) for (i in s..e) result.add(window[i].id)
        }
        return result
    }

    companion object {
        const val TOOL_NAME = "context_manage"
    }
}

// 按消息 ID 零重吐导出文件工具：直接从 Room 原始消息提取全文、指定代码块或行区间写入工作区文件，
// 省去模型重新输出数百行代码的 Token 与抄错风险，写完可衔接 workenv_apply_patch 局部修改。
class ContextExportFileTool(
    private val messages: MessageRepository,
    private val workEnvFiles: WorkEnvFileRepository? = null,
    private val workspaceRootFor: suspend (sessionId: String) -> File? = { null },
) : Tool {

    override val definition = ToolDefinition(
        name = TOOL_NAME,
        description = "直接从本会话历史消息中提取原文、指定编号的 Markdown 代码块（block_index，1-based）或行区间，零重吐写入工作区文件。" +
            "适合将之前对话里已展示的大段代码原封不动落盘后再局部修改。",
        inputSchema = buildJsonObject {
            put("type", "object")
            putJsonObject("properties") {
                putJsonObject("message_id") { put("type", "string"); put("description", "历史消息 ID（可用 context_manage action=list 查询）") }
                putJsonObject("target_path") { put("type", "string"); put("description", "目标相对路径，如 src/Foo.kt") }
                putJsonObject("block_index") { put("type", "integer"); put("description", "可选：导出第几个 Markdown 代码块（从 1 开始）") }
                putJsonObject("start_line") { put("type", "integer"); put("description", "可选：起始行号（1-based）") }
                putJsonObject("end_line") { put("type", "integer"); put("description", "可选：结束行号（1-based，含）") }
            }
            putJsonArray("required") {
                add(JsonPrimitive("message_id"))
                add(JsonPrimitive("target_path"))
            }
        },
        source = ToolSource.LOCAL,
        group = CONTEXT_VIEW_TOOL_GROUP,
        approval = ToolApprovalPolicy.ALLOW,
        access = ToolAccess.WRITE,
    )

    override suspend fun invoke(arguments: JsonObject, call: ToolCallContext): ToolResultContent {
        val sid = call.sessionId
        val messageId = arguments.str("message_id").orEmpty()
        val targetPath = arguments.str("target_path")?.trim()?.replace('\\', '/')?.removePrefix("/").orEmpty()
        if (sid.isBlank() || messageId.isBlank() || targetPath.isBlank()) {
            return ToolResultContent("需要提供有效的 sessionId、message_id 和 target_path。", isError = true)
        }
        if (targetPath.split('/').any { it == ".." || it.isEmpty() }) {
            return ToolResultContent("非法目标路径：$targetPath（禁止越界或空段）。", isError = true)
        }
        val msg = messages.getTimeline(sid).messages.firstOrNull { it.id == messageId }
            ?: return ToolResultContent("未找到消息：$messageId。", isError = true)
        val content = extractContent(ContextViewProjector.plainTextOf(msg), arguments)
            ?: return ToolResultContent("消息 $messageId 中不存在指定编号的 Markdown 代码块。", isError = true)

        val workEnvId = call.workspaceConfig?.workenvId?.takeIf { it.isNotBlank() }
        if (workEnvId != null && workEnvFiles != null) {
            val ok = workEnvFiles.writeText(workEnvId, targetPath, content)
            if (!ok) return ToolResultContent("写入工作区文件失败：$targetPath（请检查路径合法性或写入限额）。", isError = true)
            return ToolResultContent("已从消息 $messageId 零重吐导出至工作区 `$targetPath`（${content.length} 字符 / ${content.lineSequence().count()} 行）。")
        }

        val bytes = content.toByteArray(Charsets.UTF_8)
        if (bytes.size > MAX_EXPORT_BYTES) {
            return ToolResultContent("导出内容过大（${bytes.size} 字节，上限 ${MAX_EXPORT_BYTES / (1024 * 1024)}MB），请缩小范围。", isError = true)
        }
        val root = workspaceRootFor(sid)
            ?: return ToolResultContent("当前会话没有可用的工作区目录，无法导出文件。", isError = true)
        val canonicalRoot = root.canonicalFile
        val dest = File(canonicalRoot, targetPath).canonicalFile
        val rootPrefix = canonicalRoot.path.trimEnd(File.separatorChar) + File.separatorChar
        if (dest != canonicalRoot && !dest.path.startsWith(rootPrefix)) {
            return ToolResultContent("目标路径越出工作区边界：$targetPath。", isError = true)
        }
        if (dest.exists() && dest.isDirectory) {
            return ToolResultContent("目标是目录，无法导出为文件：$targetPath。", isError = true)
        }
        dest.parentFile?.mkdirs()
        val tmp = File(dest.parentFile, "${dest.name}.tmp-${System.nanoTime()}")
        try {
            tmp.writeBytes(bytes)
            runCatching {
                Files.move(tmp.toPath(), dest.toPath(), StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE)
            }.onFailure {
                Files.move(tmp.toPath(), dest.toPath(), StandardCopyOption.REPLACE_EXISTING)
            }
        } catch (e: Exception) {
            tmp.delete()
            return ToolResultContent("导出文件失败：${e.message ?: e.javaClass.simpleName}", isError = true)
        }
        return ToolResultContent("已从消息 $messageId 零重吐导出至 `$targetPath`（${content.length} 字符 / ${content.lineSequence().count()} 行）。")
    }

    companion object {
        const val TOOL_NAME = "context_export_file"
        private const val MAX_EXPORT_BYTES = 2 * 1024 * 1024
    }
}

private fun extractContent(rawText: String, args: JsonObject): String? {
    val blockIdx = args.int("block_index")
    val base = if (blockIdx != null) {
        val blocks = ContextViewProjector.extractCodeBlocks(rawText)
        blocks.firstOrNull { it.index == blockIdx }?.content ?: return null
    } else rawText
    return ContextViewProjector.extractLineRange(base, args.int("start_line"), args.int("end_line"))
}

private fun JsonObject.str(key: String): String? = (this[key] as? JsonPrimitive)?.contentOrNull

private fun JsonObject.int(key: String): Int? = (this[key] as? JsonPrimitive)?.intOrNull

private fun JsonObject.strList(key: String): List<String> =
    (this[key] as? JsonArray)
        ?.mapNotNull { (it as? JsonPrimitive)?.contentOrNull?.trim()?.takeIf(String::isNotEmpty) }
        .orEmpty()

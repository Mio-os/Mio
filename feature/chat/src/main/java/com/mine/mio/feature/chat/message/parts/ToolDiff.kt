package com.mine.mio.feature.chat.message.parts

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonPrimitive
import com.mine.mio.core.contentui.SharedPreparation
import com.mine.mio.core.model.cache.WeightedLruCache

// 工具 diff 纯模型与解析：从工具调用入参 JSON 推出「删了什么/加了什么」红绿两块。
// 四个工具名与 core:workenv 的 TOOL_NAME 常量人工对齐（协议标识符，改名需两侧同步）；
// 坏 JSON/缺参/其他工具一律返回 null，调用方回退现状渲染。
internal enum class DiffLineKind { ADDED, REMOVED }

// 一行 diff：种类（增/删）+ 文本（已切好行、截好长度，渲染层零再加工）。
internal data class DiffLine(val kind: DiffLineKind, val text: String)

// 解析产物：行序列（删块在前、增块在后）+ 形态 + 徽章计数 + 截断位（truncated 任一侧被行数上限截断，渲染层补尾注）。
internal data class ToolDiff(
    val lines: List<DiffLine>,
    val addedTotal: Int,
    val removedTotal: Int,
    val kind: Kind,
    val truncated: Boolean,
) {
    // 解析形态：UI 差异化显示的依据（如 WRITE 的「整文件覆盖写入」标注）
    internal enum class Kind { EDIT, WRITE, DELETE, MOVE }
}

private val ToolDiffDispatcher = com.mine.mio.core.contentui.ContentPreparationDispatcher
private data class DiffKey(val name: String, val arguments: String)
private class PreparedDiff(val value: ToolDiff?)
private val DiffCache = WeightedLruCache<DiffKey, PreparedDiff>(128, 8L * 1024 * 1024) { key, result ->
    key.arguments.length * 2L + result.value?.lines.orEmpty().sumOf { 2L * it.text.length + 32L }
}
private val DiffPreparation = SharedPreparation(DiffCache)

internal fun isDiffTool(name: String): Boolean = name in DiffToolNames

internal suspend fun loadToolDiff(name: String, arguments: String): ToolDiff? =
    DiffPreparation.get(DiffKey(name, arguments)) {
        withContext(ToolDiffDispatcher) { PreparedDiff(parseToolDiff(name, arguments)) }
    }.value

// 解析入口：按工具名白名单分发；不认识/解析失败 → null。
internal fun parseToolDiff(name: String, arguments: String): ToolDiff? {
    if (!isDiffTool(name) || arguments.isBlank()) return null
    val obj = runCatching { ToolDiffJson.parseToJsonElement(arguments) }.getOrNull() as? JsonObject
        ?: return null
    return when (name) {
        "workenv_edit_file" -> {
            val oldText = obj.str("old_text") ?: return null
            val newText = obj.str("new_text") ?: return null
            buildDiff(ToolDiff.Kind.EDIT, removed = oldText, added = newText)
        }
        "workenv_write_file" -> {
            val content = obj.str("content") ?: return null
            buildDiff(ToolDiff.Kind.WRITE, removed = "", added = content)
        }
        "workenv_delete_file" -> {
            val path = obj.str("path") ?: return null
            buildDiff(ToolDiff.Kind.DELETE, removed = path, added = "")
        }
        "workenv_move_file" -> {
            val source = obj.str("source") ?: return null
            val destination = obj.str("destination") ?: return null
            buildDiff(ToolDiff.Kind.MOVE, removed = source, added = destination)
        }
        else -> null
    }
}

// 四形态统一构造：按行切分 + 单行字符上限 + 单侧行数上限截断；徽章计数取截断前真值。
private fun buildDiff(kind: ToolDiff.Kind, removed: String, added: String): ToolDiff {
    val removedLines = removed.splitToLines()
    val addedLines = added.splitToLines()
    val truncated = removedLines.size > MaxLinesPerSide || addedLines.size > MaxLinesPerSide
    val lines = buildList {
        removedLines.take(MaxLinesPerSide).forEach { add(DiffLine(DiffLineKind.REMOVED, clipLine(it))) }
        addedLines.take(MaxLinesPerSide).forEach { add(DiffLine(DiffLineKind.ADDED, clipLine(it))) }
    }
    return ToolDiff(
        lines = lines,
        addedTotal = addedLines.size,
        removedTotal = removedLines.size,
        kind = kind,
        truncated = truncated,
    )
}

// 空文本 = 0 行（纯删除是正当形态）；\r\n 行尾归一（显示面）。
private fun String.splitToLines(): List<String> =
    if (isEmpty()) emptyList() else replace("\r\n", "\n").split('\n')

// 单行字符上限：超长行截断加省略号（管单行巨文本的渲染成本）。
private fun clipLine(line: String): String =
    if (line.length <= MaxCharsPerLine) line else line.take(MaxCharsPerLine) + "…"

// 字段读取：值不是字符串原语（缺参/对象/数组）→ null，由调用方回退。
private fun JsonObject.str(key: String): String? = runCatching { this[key]?.jsonPrimitive?.contentOrNull }.getOrNull()

// 解析用 Json：宽松模式即可（只读字段，不映射对象）。
private val ToolDiffJson = Json { ignoreUnknownKeys = true }

// 单侧行数上限（截断阈值，渲染成本兜底；完整内容在请求参数 JSON 段）。
private const val MaxLinesPerSide = 50

// 单行字符上限。
private const val MaxCharsPerLine = 500

private val DiffToolNames = setOf(
    "workenv_edit_file", "workenv_write_file", "workenv_delete_file", "workenv_move_file",
)

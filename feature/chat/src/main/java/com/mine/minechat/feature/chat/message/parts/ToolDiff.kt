package com.mine.minechat.feature.chat.message.parts

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonPrimitive

/**
 * 工具 diff 纯模型与解析（工具 diff 预览，design/功能/工具diff预览/方案.md）：
 * 从工具调用入参 JSON 直接推出「删了什么 / 加了什么」——红绿两块，零协议改动。
 *
 * ⚠ 工具名协议串：下列四名与 core:workenv 各 *Tools.kt 的 `TOOL_NAME` 常量**人工对齐**
 * （feature:chat 不依赖 core:workenv，无法引用；名字是模型侧协议标识符，改名需两侧同步）。
 * 坏 JSON / 缺参 / 其他工具一律返回 null，调用方回退现状渲染（其他工具零影响）。
 * 换行切分：空文本 = 0 行；徽章计数 = 截断**前**的真实行数（诚实计数，截断只是显示面的事）。
 */
internal enum class DiffLineKind { ADDED, REMOVED }

/** 一行 diff：种类（增/删）+ 文本（已按行切好、已按字符上限截好，渲染层零再加工）。 */
internal data class DiffLine(val kind: DiffLineKind, val text: String)

/**
 * 解析产物：行序列（删行块在前、增行块在后）+ 形态 + 徽章计数 + 截断位。
 *
 * @property kind 形态（[Kind]）：EDIT 红绿对照 / WRITE 全绿整文件覆盖 / DELETE 单行红 / MOVE 红一行绿一行
 * @property truncated 任一侧被行数上限截断（渲染层补尾注；完整内容仍在请求参数 JSON 段）
 */
internal data class ToolDiff(
    val lines: List<DiffLine>,
    val addedTotal: Int,
    val removedTotal: Int,
    val kind: Kind,
    val truncated: Boolean,
) {
    /** 解析形态：UI 差异化显示的依据（如 WRITE 的「整文件覆盖写入」标注），不再往模型塞专属布尔。 */
    internal enum class Kind { EDIT, WRITE, DELETE, MOVE }
}

/** 解析入口：按工具名白名单分发；不认识 / 解析失败 → null。 */
internal fun parseToolDiff(name: String, arguments: String): ToolDiff? {
    if (arguments.isBlank()) return null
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

/**
 * 四形态统一构造（delete/move 是它的单行退化形：无截断、计数恒 0/1 或 1/1）：
 * 按行切分 + 单行字符上限 + 单侧行数上限截断；徽章计数取截断前真值。
 */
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

/** 空文本 = 0 行（new_text 空串 = 纯删除，是正当形态不是缺参）；\r\n 行尾归一（显示面）。 */
private fun String.splitToLines(): List<String> =
    if (isEmpty()) emptyList() else replace("\r\n", "\n").split('\n')

/** 单行字符上限：超长行截断加省略号（横向滚动管宽度，这里管的是单行巨文本的渲染成本）。 */
private fun clipLine(line: String): String =
    if (line.length <= MaxCharsPerLine) line else line.take(MaxCharsPerLine) + "…"

/** 字段读取：值不是字符串原语（缺参 / 对象 / 数组）→ null，由调用方回退。 */
private fun JsonObject.str(key: String): String? = runCatching { this[key]?.jsonPrimitive?.contentOrNull }.getOrNull()

/** 解析用 Json：宽松模式即可（只读字段，不映射对象）。 */
private val ToolDiffJson = Json { ignoreUnknownKeys = true }

/** 单侧行数上限（截断阈值，渲染成本兜底；完整内容在请求参数 JSON 段）。 */
private const val MaxLinesPerSide = 50

/** 单行字符上限。 */
private const val MaxCharsPerLine = 500

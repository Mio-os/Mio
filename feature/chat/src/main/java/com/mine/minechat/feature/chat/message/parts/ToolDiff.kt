package com.mine.minechat.feature.chat.message.parts

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonPrimitive

/**
 * 工具 diff 纯模型与解析（工具 diff 预览，design/功能/工具diff预览/方案.md）：
 * 从工具调用入参 JSON 直接推出「删了什么 / 加了什么」——红绿两块，零协议改动。
 *
 * 白名单只认 workenv 四件（方案 D-既定边界）：edit / write / delete / move；
 * 坏 JSON / 缺参 / 其他工具一律返回 null，调用方回退现状渲染（其他工具零影响）。
 * 换行切分：空文本 = 0 行；徽章计数 = 截断**前**的真实行数（诚实计数，截断只是显示面的事）。
 */
internal enum class DiffLineKind { ADDED, REMOVED }

/** 一行 diff：种类（增/删）+ 文本（已按行切好、已按字符上限截好，渲染层零再加工）。 */
internal data class DiffLine(val kind: DiffLineKind, val text: String)

/**
 * 解析产物：行序列（edit = 红块在前绿块在后）+ 徽章计数 + 两个显示位标志。
 *
 * @property truncated 任一侧被行数上限截断（渲染层补尾注；完整内容仍在请求参数 JSON 段）
 * @property overwrite write 专属：整文件覆盖写入（拿不到旧内容，全绿是诚实上限，UI 加标注）
 */
internal data class ToolDiff(
    val lines: List<DiffLine>,
    val addedTotal: Int,
    val removedTotal: Int,
    val truncated: Boolean,
    val overwrite: Boolean,
)

/** 解析入口：按工具名白名单分发；不认识 / 解析失败 → null。 */
internal fun parseToolDiff(name: String, arguments: String): ToolDiff? {
    if (arguments.isBlank()) return null
    val obj = runCatching { ToolDiffJson.parseToJsonElement(arguments) }.getOrNull() as? JsonObject
        ?: return null
    return when (name) {
        "workenv_edit_file" -> {
            val oldText = obj.str("old_text") ?: return null
            val newText = obj.str("new_text") ?: return null
            buildDiff(removed = oldText, added = newText, overwrite = false)
        }
        "workenv_write_file" -> {
            val content = obj.str("content") ?: return null
            buildDiff(removed = "", added = content, overwrite = true)
        }
        "workenv_delete_file" -> {
            val path = obj.str("path") ?: return null
            ToolDiff(
                lines = listOf(DiffLine(DiffLineKind.REMOVED, path)),
                addedTotal = 0,
                removedTotal = 1,
                truncated = false,
                overwrite = false,
            )
        }
        "workenv_move_file" -> {
            val source = obj.str("source") ?: return null
            val destination = obj.str("destination") ?: return null
            ToolDiff(
                lines = listOf(
                    DiffLine(DiffLineKind.REMOVED, source),
                    DiffLine(DiffLineKind.ADDED, destination),
                ),
                addedTotal = 1,
                removedTotal = 1,
                truncated = false,
                overwrite = false,
            )
        }
        else -> null
    }
}

/** edit/write 共用：按行切分 + 单行字符上限 + 单侧行数上限截断；徽章计数取截断前真值。 */
private fun buildDiff(removed: String, added: String, overwrite: Boolean): ToolDiff {
    val removedLines = removed.splitToLines()
    val addedLines = added.splitToLines()
    val removedTotal = removedLines.size
    val addedTotal = addedLines.size
    val truncated = removedTotal > MaxLinesPerSide || addedTotal > MaxLinesPerSide
    val lines = buildList {
        removedLines.take(MaxLinesPerSide).forEach { add(DiffLine(DiffLineKind.REMOVED, clipLine(it))) }
        addedLines.take(MaxLinesPerSide).forEach { add(DiffLine(DiffLineKind.ADDED, clipLine(it))) }
    }
    return ToolDiff(
        lines = lines,
        addedTotal = addedTotal,
        removedTotal = removedTotal,
        truncated = truncated,
        overwrite = overwrite,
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

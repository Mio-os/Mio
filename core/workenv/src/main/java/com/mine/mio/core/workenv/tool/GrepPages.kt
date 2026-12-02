package com.mine.mio.core.workenv.tool

import com.mine.mio.core.workenv.env.PrivilegedFileBridge
import com.mine.mio.core.workenv.env.PrivilegedFileOps
import com.mine.mio.core.workenv.filecore.GrepHit
import com.mine.mio.core.workenv.filecore.KotlinSearch
import java.io.File

// grep 结果工具层后处理（纯函数，单测直钉）：分页 / 三种输出模式 / 上下文行块。
// 引擎（rg/kotlin）只管「扫出命中」，模式/分页/上下文全部在这层做——双轨语义天然一致。
// pathPrefix = 逻辑绝对路径前缀回填；文件现场读取恒用未前缀 relPath。
internal object GrepPages {

    // 分页：跳过前 offset 条再取 headLimit 条
    fun <T> page(items: List<T>, offset: Int, headLimit: Int): List<T> =
        items.drop(offset).take(headLimit)

    // 还有更多没进本页？（引擎扫描被硬顶截断，或总数 > offset + 本页条数）
    fun hasMore(total: Int, offset: Int, returned: Int, engineTruncated: Boolean): Boolean =
        engineTruncated || total > offset + returned

    // content 行：`path:行号: text`；showLineNumbers=false → `path: text`
    fun contentLines(hits: List<GrepHit>, showLineNumbers: Boolean, pathPrefix: String = ""): List<String> =
        hits.map { hit ->
            if (showLineNumbers) "$pathPrefix${hit.relPath}:${hit.lineNumber}: ${hit.text}"
            else "$pathPrefix${hit.relPath}: ${hit.text}"
        }

    // content + 上下文行：每个命中一块（前 before 行 + 命中行 + 后 after 行），块间 `--` 分隔。
    // 上下文行现场读文件；读失败/越界 = 只剩命中行，绝不拖垮整块。命中行用引擎已截断的原文。
    fun contextLines(
        hits: List<GrepHit>,
        root: File?,
        before: Int,
        after: Int,
        showLineNumbers: Boolean,
        pathPrefix: String = "",
        privilegedBridge: PrivilegedFileBridge? = null,
    ): List<String> {
        if (before <= 0 && after <= 0) return contentLines(hits, showLineNumbers, pathPrefix)
        val out = mutableListOf<String>()
        hits.forEachIndexed { index, hit ->
            if (index > 0) out += "--"
            val file = root?.let { File(it, hit.relPath) }
            val window = if (file != null) readWindow(file, hit.lineNumber, before, after, privilegedBridge) else emptyMap()
            for (lineNo in (hit.lineNumber - before).coerceAtLeast(1)..hit.lineNumber + after) {
                // 命中行恒在；上下文行缺（越界/读失败）跳过
                val text = if (lineNo == hit.lineNumber) hit.text else window[lineNo] ?: continue
                out += if (showLineNumbers) {
                    "$pathPrefix${hit.relPath}:$lineNo: ${KotlinSearch.truncateLine(text)}"
                } else {
                    "$pathPrefix${hit.relPath}: ${KotlinSearch.truncateLine(text)}"
                }
            }
        }
        return out
    }

    // files_with_matches 行：去重文件路径（首次出现序）
    fun fileLines(hits: List<GrepHit>, pathPrefix: String = ""): List<String> =
        hits.map { "$pathPrefix${it.relPath}" }.distinct()

    // count 行：`path: N`（每文件命中数，首次出现序）
    fun countLines(hits: List<GrepHit>, pathPrefix: String = ""): List<String> =
        hits.groupingBy { it.relPath }.eachCount().map { (path, n) -> "$pathPrefix$path: $n" }

    // 读 [center-before, center+after] 窗口行（行号 → 内容；读失败 = 空表）
    private fun readWindow(
        file: File,
        center: Int,
        before: Int,
        after: Int,
        privilegedBridge: PrivilegedFileBridge?,
    ): Map<Int, String> {
        val from = (center - before).coerceAtLeast(1)
        val to = center + after
        val window = mutableMapOf<Int, String>()
        if (file.isFile && file.canRead()) {
            runCatching {
                file.useLines { seq ->
                    var lineNo = 0
                    for (line in seq) {
                        lineNo++
                        if (lineNo in from..to) window[lineNo] = line
                        if (lineNo >= to) break
                    }
                }
            }
            return window
        }
        val lines = PrivilegedFileOps.readAllLinesOrNull(file, privilegedBridge) ?: return window
        for (lineNo in from..minOf(to, lines.size)) {
            window[lineNo] = lines[lineNo - 1]
        }
        return window
    }
}

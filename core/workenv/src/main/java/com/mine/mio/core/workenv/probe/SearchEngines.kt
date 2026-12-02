package com.mine.mio.core.workenv.probe

import com.mine.mio.core.model.WorkEnvFileEntry
import com.mine.mio.core.workenv.env.PrivilegedFileBridge
import com.mine.mio.core.workenv.env.PrivilegedFileOps
import com.mine.mio.core.workenv.filecore.GlobMatcher
import com.mine.mio.core.workenv.filecore.GrepHit
import com.mine.mio.core.workenv.filecore.KotlinSearch
import com.mine.mio.core.workenv.filecore.WorkEnvLimits
import java.io.File

// grep 结果 + 实际生效引擎名（工具输出尾注用：engine=ripgrep / kotlin）
data class GrepOutcome(
    val hits: List<GrepHit>,
    val truncated: Boolean,
    val engine: String,
)

// glob 结果 + 实际生效引擎名
data class GlobOutcome(
    val entries: List<WorkEnvFileEntry>,
    val engine: String,
)

// 搜索引擎选择器（降级链执行点）：ripgrep 在场先跑，任何失败即时回落 Kotlin（尾注 engine）。
// 两侧 glob 语义对齐（不含 / 匹配 basename、含 / 匹配完整路径）；rg 支持花括号而回退明确拒绝。
// 当目标目录超出 App UID 权限且特权桥就绪时，直接以高权限调用 App 自带 librg.so。
class SearchEngines(
    private val ripgrep: RipgrepRunner,
    private val privilegedBridge: PrivilegedFileBridge? = null,
) {

    fun grep(
        root: File,
        startRel: String?,
        pattern: String,
        ignoreCase: Boolean,
        globPattern: String?,
        maxResults: Int = WorkEnvLimits.SEARCH_MAX_RESULTS,
    ): GrepOutcome {
        val start = startDir(root, startRel)
        if ((!start.isDirectory || !start.canRead()) && privilegedBridge?.isActive() == true) {
            val rg = ripgrep.binaryFile
            if (rg != null) {
                val argv = RipgrepRunner.grepArgv(rg.absolutePath, pattern, ignoreCase, globPattern) + (startRel ?: ".")
                val res = privilegedBridge.runRipgrep(argv, root.path, maxResults)
                if (res != null && (res.first == 0 || res.first == 1)) {
                    return when (val parsed = ripgrep.parseHits(res.second, maxResults)) {
                        is RgOutcome.Hits -> GrepOutcome(parsed.hits, parsed.truncated, ENGINE_RIPGREP)
                        is RgOutcome.NoHits -> GrepOutcome(emptyList(), truncated = false, ENGINE_RIPGREP)
                        is RgOutcome.Failure -> GrepOutcome(emptyList(), truncated = false, ENGINE_RIPGREP)
                    }
                }
            }
        }
        if (ripgrep.available) {
            when (val outcome = ripgrep.grep(root, startRel, pattern, ignoreCase, globPattern, maxResults)) {
                is RgOutcome.Hits -> return GrepOutcome(outcome.hits, outcome.truncated, ENGINE_RIPGREP)
                is RgOutcome.NoHits -> return GrepOutcome(emptyList(), truncated = false, ENGINE_RIPGREP)
                is RgOutcome.Failure -> Unit // 落下去走 Kotlin 回退
            }
        }
        val regex = if (ignoreCase) Regex(pattern, RegexOption.IGNORE_CASE) else Regex(pattern)
        val globRegex = globPattern?.takeIf { it.isNotBlank() }?.let { GlobMatcher.toRegex(it) }
        val (hits, truncated) = KotlinSearch.grep(root, start, regex, globRegex, globPattern, maxResults)
        return GrepOutcome(hits, truncated, ENGINE_KOTLIN)
    }

    fun glob(
        root: File,
        startRel: String?,
        pattern: String,
        maxEntries: Int = WorkEnvLimits.LIST_MAX_ENTRIES,
    ): GlobOutcome {
        val start = startDir(root, startRel)
        if ((!start.isDirectory || !start.canRead()) && privilegedBridge?.isActive() == true) {
            val rg = ripgrep.binaryFile
            if (rg != null) {
                val argv = RipgrepRunner.filesArgv(rg.absolutePath, pattern) + (startRel ?: ".")
                val res = privilegedBridge.runRipgrep(argv, root.path, maxEntries)
                if (res != null && (res.first == 0 || res.first == 1)) {
                    val entries = res.second
                        .asSequence()
                        .map { it.trim().removePrefix("./") }
                        .filter { it.isNotEmpty() }
                        .take(maxEntries)
                        .map { rel ->
                            val full = File(root, rel)
                            val st = privilegedBridge.stat(full.path)
                            WorkEnvFileEntry(
                                name = full.name,
                                relPath = rel,
                                isDirectory = st.isDirectory,
                                sizeBytes = st.sizeBytes,
                                lastModified = st.lastModifiedMs,
                            )
                        }
                        .toList()
                    return GlobOutcome(entries, ENGINE_RIPGREP)
                }
            }
        }
        if (ripgrep.available) {
            when (val outcome = ripgrep.listFiles(root, startRel, pattern)) {
                is RgFilesOutcome.Files -> {
                    val entries = outcome.relPaths
                        .take(maxEntries)
                        .mapNotNull { rel -> File(root, rel).takeIf { it.exists() }?.let { toEntry(root, it) } }
                    return GlobOutcome(entries, ENGINE_RIPGREP)
                }
                is RgFilesOutcome.Failure -> Unit // 落下去走 Kotlin 回退
            }
        }
        val regex = GlobMatcher.toRegex(pattern)
        return GlobOutcome(KotlinSearch.globWalk(root, start, regex, pattern, maxEntries), ENGINE_KOTLIN)
    }

    // startRel 已由上层校验；这里只做兜底（不存在/非目录 ⇒ 空结果由走树自然产出）
    private fun startDir(root: File, startRel: String?): File {
        val canonRoot = PrivilegedFileOps.safeCanonical(root)
        return if (startRel.isNullOrBlank()) canonRoot else File(canonRoot, startRel)
    }

    private fun toEntry(root: File, file: File) = WorkEnvFileEntry(
        name = file.name,
        relPath = file.canonicalFile.relativeTo(root.canonicalFile).path.replace(File.separatorChar, '/'),
        isDirectory = file.isDirectory,
        sizeBytes = if (file.isFile) file.length() else 0L,
        lastModified = file.lastModified(),
    )

    companion object {
        const val ENGINE_RIPGREP = "ripgrep"
        const val ENGINE_KOTLIN = "kotlin"
    }
}

package com.mine.minechat.core.workenv.probe

import com.mine.minechat.core.model.WorkEnvFileEntry
import com.mine.minechat.core.workenv.filecore.GlobMatcher
import com.mine.minechat.core.workenv.filecore.GrepHit
import com.mine.minechat.core.workenv.filecore.KotlinSearch
import com.mine.minechat.core.workenv.filecore.WorkEnvLimits
import java.io.File

/** grep 结果 + 实际生效引擎名（工具输出尾注用：engine=ripgrep / kotlin）。 */
data class GrepOutcome(
    val hits: List<GrepHit>,
    val truncated: Boolean,
    val engine: String,
)

/** glob 结果 + 实际生效引擎名。 */
data class GlobOutcome(
    val entries: List<WorkEnvFileEntry>,
    val engine: String,
)

/**
 * 搜索引擎选择器（方案 L1 降级链的执行点）：ripgrep 在场先跑，**任何失败即时回落 Kotlin**
 * （结果尾注 engine 让模型与用户都能看见现在跑的是哪台引擎）。
 *
 * 两侧 glob 语义对齐：模式不含 `/` ⇒ 匹配 basename 任意深度（rg 的 gitignore 缺省语义 ≡
 * [GlobMatcher] 口径）；含 `/` ⇒ 匹配完整相对路径。差异知情项：rg 侧支持 `{a,b}` 花括号而
 * Kotlin 回退明确拒绝（可读错误），不静默错配。
 */
class SearchEngines(
    private val ripgrep: RipgrepRunner,
) {

    fun grep(
        root: File,
        startRel: String?,
        pattern: String,
        ignoreCase: Boolean,
        globPattern: String?,
        maxResults: Int = WorkEnvLimits.SEARCH_MAX_RESULTS,
    ): GrepOutcome {
        if (ripgrep.available) {
            when (val outcome = ripgrep.grep(root, startRel, pattern, ignoreCase, globPattern, maxResults)) {
                is RgOutcome.Hits -> return GrepOutcome(outcome.hits, outcome.truncated, ENGINE_RIPGREP)
                is RgOutcome.NoHits -> return GrepOutcome(emptyList(), truncated = false, ENGINE_RIPGREP)
                is RgOutcome.Failure -> Unit // 落下去走 Kotlin 回退
            }
        }
        val regex = if (ignoreCase) Regex(pattern, RegexOption.IGNORE_CASE) else Regex(pattern)
        val globRegex = globPattern?.takeIf { it.isNotBlank() }?.let { GlobMatcher.toRegex(it) }
        val start = startDir(root, startRel)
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

    /** startRel 已由上层 PathGuard 校验；这里只做防御性兜底（不存在/非目录 ⇒ 空结果由走树自然产出）。 */
    private fun startDir(root: File, startRel: String?): File =
        if (startRel.isNullOrBlank()) root.canonicalFile else File(root.canonicalFile, startRel)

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

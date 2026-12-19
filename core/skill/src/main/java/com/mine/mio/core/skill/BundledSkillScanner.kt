package com.mine.mio.core.skill

import com.mine.mio.core.domain.repository.BundledSkill
import java.io.ByteArrayOutputStream
import java.io.File

// 只读随包技能根（例如已启用插件的 plugins/<id>/skills 目录）。
data class BundledSkillRoot(
    val namespace: String,
    val label: String,
    val dir: File,
)

internal enum class BoundedReadError { TOO_LARGE, IO_ERROR }

internal sealed interface BoundedReadResult {
    data class Ok(val text: String) : BoundedReadResult
    data class Fail(val error: BoundedReadError) : BoundedReadResult
}

// 先查 file.length() 再流式按 maxBytes+1 硬顶读取，杜绝大文件一次性整读进堆引发 OOM。
internal fun readUtf8Bounded(file: File, maxBytes: Int): BoundedReadResult {
    if (file.length() > maxBytes.toLong()) {
        return BoundedReadResult.Fail(BoundedReadError.TOO_LARGE)
    }
    return try {
        val out = ByteArrayOutputStream(minOf(file.length().coerceAtLeast(0L), maxBytes.toLong()).toInt())
        val buf = ByteArray(8 * 1024)
        var total = 0
        file.inputStream().use { input ->
            while (true) {
                val want = minOf(buf.size, maxBytes + 1 - total)
                val n = input.read(buf, 0, want)
                if (n < 0) break
                total += n
                if (total > maxBytes) {
                    return BoundedReadResult.Fail(BoundedReadError.TOO_LARGE)
                }
                out.write(buf, 0, n)
            }
        }
        BoundedReadResult.Ok(String(out.toByteArray(), Charsets.UTF_8))
    } catch (_: Throwable) {
        BoundedReadResult.Fail(BoundedReadError.IO_ERROR)
    }
}

// 扫描并安全读取随包技能（同时支持 <name>/SKILL.md 目录形态与 <name>.md 平铺形态）。
internal object BundledSkillScanner {
    private const val DEFAULT_LIST_MAX_BYTES = 1_000_000

    fun list(roots: List<BundledSkillRoot>): List<BundledSkill> = buildList {
        roots.forEach { root ->
            if (!root.dir.isDirectory) return@forEach
            root.dir.listFiles()?.sortedBy { it.name.lowercase() }?.forEach { entry ->
                val (entryKey, file) = when {
                    entry.isDirectory -> entry.name to File(entry, SkillFrontmatter.FILE_NAME)
                    entry.isFile && entry.name.endsWith(".md") -> entry.nameWithoutExtension to entry
                    else -> return@forEach
                }
                if (!file.isFile) return@forEach
                val text = (readUtf8Bounded(file, DEFAULT_LIST_MAX_BYTES) as? BoundedReadResult.Ok)?.text ?: return@forEach
                val parsed = runCatching { SkillFrontmatter.parse(text) }.getOrNull() ?: return@forEach
                add(
                    BundledSkill(
                        id = "${root.namespace}/$entryKey",
                        name = parsed.name,
                        description = parsed.description,
                        sourceLabel = root.label,
                    ),
                )
            }
        }
    }

    fun read(roots: List<BundledSkillRoot>, id: String, maxBytes: Int): String? {
        val slash = id.indexOf('/')
        if (slash <= 0 || slash >= id.lastIndex) return null
        val namespace = id.substring(0, slash)
        val entryKey = id.substring(slash + 1)
        if (entryKey.contains('/') || entryKey.contains('\\') || entryKey == "." || entryKey == "..") return null
        val root = roots.firstOrNull { it.namespace == namespace } ?: return null
        if (!root.dir.isDirectory) return null
        val rootCanonical = runCatching { root.dir.canonicalFile }.getOrNull() ?: return null
        val candidates = listOf(
            File(File(rootCanonical, entryKey), SkillFrontmatter.FILE_NAME),
            File(rootCanonical, "$entryKey.md"),
        )
        val target = candidates.firstOrNull { it.isFile } ?: return null
        val targetCanonical = runCatching { target.canonicalFile }.getOrNull() ?: return null
        if (!targetCanonical.path.startsWith(rootCanonical.path + File.separator)) return null
        return (readUtf8Bounded(targetCanonical, maxBytes) as? BoundedReadResult.Ok)?.text
    }
}

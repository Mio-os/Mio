package com.mine.mio.core.skill

import com.mine.mio.core.domain.repository.BundledSkill
import java.io.File

// 只读随包技能根（例如已启用插件的 plugins/<id>/skills 目录）。
data class BundledSkillRoot(
    val namespace: String,
    val label: String,
    val dir: File,
)

// 扫描并安全读取随包技能（同时支持 <name>/SKILL.md 目录形态与 <name>.md 平铺形态）。
internal object BundledSkillScanner {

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
                val parsed = runCatching { SkillFrontmatter.parse(file.readText()) }.getOrNull() ?: return@forEach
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
        val bytes = runCatching { targetCanonical.readBytes() }.getOrNull() ?: return null
        if (bytes.size > maxBytes) return null
        return String(bytes, Charsets.UTF_8)
    }
}

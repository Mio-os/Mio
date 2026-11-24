package com.mine.mio.core.skill

import com.mine.mio.core.domain.repository.BundledSkill
import com.mine.mio.core.domain.repository.ListSkillResult
import com.mine.mio.core.domain.repository.SkillRepository
import com.mine.mio.core.model.SkillFileEntry
import com.mine.mio.core.model.SkillSummary
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.security.MessageDigest

// 技能仓库实现：文件系统即真相（skillsDir/<name>/SKILL.md + 附属文件树）。
// 失败态一律 null/false + errorMessage，绝不抛；路径守卫 = canonical 前缀校验（拒 ../ 越界与绝对路径）。
class SkillRepositoryImpl(
    private val skillsDir: File,
    private val bundledRoots: () -> List<BundledSkillRoot> = { emptyList() },
) : SkillRepository {

    // 读上限（1MB）：技能指令正文远小于此，超限多半是拿错文件
    private val readMaxBytes = 1_000_000

    @Volatile
    private var lastError: String? = null

    override val errorMessage: String?
        get() = lastError

    override suspend fun list(): ListSkillResult = withContext(Dispatchers.IO) {
        lastError = null
        if (!skillsDir.isDirectory) {
            skillsDir.mkdirs()
        }
        val summaries = mutableListOf<SkillSummary>()
        skillsDir.listFiles()?.sortedBy { it.name.lowercase() }?.forEach { entry ->
            when {
                entry.isDirectory -> summaryForDir(entry)?.let { summaries += it }
                entry.isFile && entry.name.endsWith(".md") -> summaryForFlatFile(entry)?.let { summaries += it }
            }
        }
        ListSkillResult(summaries)
    }

    override suspend fun create(name: String): Boolean = withContext(Dispatchers.IO) {
        lastError = null
        val safeName = sanitizeName(name)
        if (safeName == null) {
            lastError = "技能名只能用中文、字母、数字、连字符与下划线"
            return@withContext false
        }
        val dir = File(skillsDir, safeName)
        if (dir.exists() || File(skillsDir, "$safeName.md").exists()) {
            lastError = "已有同名技能"
            return@withContext false
        }
        // 只建目录：SKILL.md 与附属文件由用户在详情页自建（2026-11-10 用户裁定，不自动生成）
        if (!dir.mkdirs()) {
            lastError = "创建目录失败"
            return@withContext false
        }
        true
    }

    override fun skillMdTemplate(skillName: String): String =
        SkillFrontmatter.template(skillName, "（一句话描述：这个技能做什么、什么时候用）")

    override suspend fun delete(name: String): Boolean = withContext(Dispatchers.IO) {
        lastError = null
        val dir = skillDir(name)
        if (dir != null) return@withContext dir.deleteRecursively()
        val flat = flatSkillFile(name) ?: return@withContext false
        lastError = null
        flat.delete()
    }

    override suspend fun tree(name: String, relPath: String): List<SkillFileEntry>? = withContext(Dispatchers.IO) {
        lastError = null
        val base = resolve(name, relPath) ?: return@withContext null
        if (!base.isDirectory) return@withContext null
        val files = base.listFiles()
        if (files == null) {
            lastError = "无法读取目录"
            return@withContext null
        }
        files.sortedWith(compareBy<File> { !it.isDirectory }.thenBy { it.name.lowercase() })
            .map { f ->
                SkillFileEntry(
                    relPath = joinRel(relPath, f.name),
                    name = f.name,
                    isDir = f.isDirectory,
                    sizeBytes = if (f.isFile) f.length() else 0L,
                )
            }
    }

    override suspend fun readText(name: String, relPath: String): String? = withContext(Dispatchers.IO) {
        lastError = null
        val rel = relPath.trim().replace('\\', '/')
        val file = resolve(name, relPath)
            ?: (if (rel == SkillFrontmatter.FILE_NAME) flatSkillFile(name)?.also { lastError = null } else null)
            ?: return@withContext null
        if (!file.isFile) {
            lastError = "文件不存在"
            return@withContext null
        }
        val bytes = file.readBytes()
        if (bytes.size > readMaxBytes) {
            lastError = "文件超过 1MB，不支持在线编辑"
            return@withContext null
        }
        String(bytes, Charsets.UTF_8)
    }

    override suspend fun writeText(name: String, relPath: String, content: String): Boolean =
        withContext(Dispatchers.IO) {
            lastError = null
            val file = resolve(name, relPath, allowMissing = true) ?: return@withContext false
            if (file.parentFile?.isDirectory != true) {
                lastError = "父目录不存在"
                return@withContext false
            }
            runCatching { file.writeText(content) }.isSuccess.also {
                if (!it) lastError = "写入失败"
            }
        }

    override suspend fun createFolder(name: String, relPath: String): Boolean = withContext(Dispatchers.IO) {
        lastError = null
        val target = resolve(name, relPath, allowMissing = true) ?: return@withContext false
        if (target.parentFile?.isDirectory != true) {
            lastError = "父目录不存在"
            return@withContext false
        }
        runCatching { target.mkdirs() }.getOrDefault(false).also {
            if (!it) lastError = "目录已存在或创建失败"
        }
    }

    override suspend fun deleteEntry(name: String, relPath: String): Boolean = withContext(Dispatchers.IO) {
        lastError = null
        if (relPath.isBlank()) {
            lastError = "不能在资产页删技能根（请回列表页删除）"
            return@withContext false
        }
        val target = resolve(name, relPath) ?: return@withContext false
        if (target.isDirectory) target.deleteRecursively() else target.delete()
    }

    override suspend fun listBundled(): List<BundledSkill> = withContext(Dispatchers.IO) {
        BundledSkillScanner.list(bundledRoots())
    }

    override suspend fun readBundled(id: String): String? = withContext(Dispatchers.IO) {
        BundledSkillScanner.read(bundledRoots(), id, readMaxBytes)
    }

    // ---- 内部：路径与扫描 ----

    // 技能根（目录形态）：入口先净化名称并校验 canonical 前缀，杜绝 ../ 跨目录选中兄弟资源。
    private fun skillDir(name: String): File? {
        val safeName = sanitizeName(name) ?: run {
            lastError = "技能名非法"
            return null
        }
        val root = runCatching { skillsDir.canonicalFile }.getOrNull() ?: return null
        val dir = runCatching { File(root, safeName).canonicalFile }.getOrNull() ?: return null
        if (!dir.path.startsWith(root.path + File.separator)) {
            lastError = "路径越界"
            return null
        }
        return dir.takeIf { it.isDirectory }
    }

    // 技能根（平铺单文件形态 <name>.md）：与目录形态共享同一套名称净化与 canonical 前缀校验。
    private fun flatSkillFile(name: String): File? {
        val safeName = sanitizeName(name) ?: run {
            lastError = "技能名非法"
            return null
        }
        val root = runCatching { skillsDir.canonicalFile }.getOrNull() ?: return null
        val file = runCatching { File(root, "$safeName.md").canonicalFile }.getOrNull() ?: return null
        if (!file.path.startsWith(root.path + File.separator)) {
            lastError = "路径越界"
            return null
        }
        return file.takeIf { it.isFile }
    }

    // 技能内路径解析：canonical 前缀守卫（防 ../ 越界逃逸）；allowMissing = 目标可不存在（新建用）
    private fun resolve(name: String, relPath: String, allowMissing: Boolean = false): File? {
        val dir = skillDir(name) ?: run {
            if (lastError == null) lastError = "技能不存在"
            return null
        }
        val rel = relPath.trim().replace('\\', '/')
        if (rel.startsWith("/") || rel.startsWith("..")) {
            lastError = "路径非法"
            return null
        }
        val target = if (rel.isEmpty()) dir else File(dir, rel)
        val canonical = runCatching { target.canonicalFile }.getOrNull() ?: run {
            lastError = "路径非法"
            return null
        }
        if (canonical != dir && !canonical.path.startsWith(dir.path + File.separator)) {
            lastError = "路径越界"
            return null
        }
        if (!allowMissing && !canonical.exists()) {
            lastError = "路径不存在"
            return null
        }
        return canonical
    }

    // 目录形态摘要：SKILL.md 在场 = 解析 frontmatter；缺 = hasSkillMd=false 仍列出（描述给降级文案）
    private fun summaryForDir(dir: File): SkillSummary? {
        val skillMd = File(dir, SkillFrontmatter.FILE_NAME)
        val parsed = if (skillMd.isFile) {
            runCatching { SkillFrontmatter.parse(skillMd.readText()) }.getOrNull()
        } else {
            null
        }
        val description = parsed?.description
            ?: if (skillMd.isFile) "（SKILL.md 缺少 name/description，编目时将被忽略）" else "（缺 SKILL.md）"
        return SkillSummary(
            name = dir.name,
            description = description,
            fileCount = countFiles(dir),
            hasSkillMd = skillMd.isFile,
            lastModifiedMillis = skillMd.takeIf { it.isFile }?.lastModified() ?: dir.lastModified(),
        )
    }

    // 平铺形态摘要：<name>.md 单文件即一个技能（宽容：无附属目录）
    private fun summaryForFlatFile(file: File): SkillSummary? {
        val parsed = runCatching { SkillFrontmatter.parse(file.readText()) }.getOrNull() ?: return null
        return SkillSummary(
            name = file.nameWithoutExtension,
            description = parsed.description,
            fileCount = 1,
            hasSkillMd = true,
            lastModifiedMillis = file.lastModified(),
        )
    }

    private fun countFiles(dir: File): Int = dir.walkTopDown().count { it.isFile }

    private fun joinRel(parent: String, child: String): String =
        if (parent.isBlank()) child else "$parent/$child"

    // 技能名净化：拒路径分隔符/点号开头/空白；允许中文（目录名即技能名，服务中文用户）
    private fun sanitizeName(raw: String): String? {
        val name = raw.trim()
        if (name.isEmpty() || name.length > 64) return null
        if (name.contains('/') || name.contains('\\')) return null
        if (name == "." || name == ".." || name.startsWith(".")) return null
        if (name.any { it.code == 0 } ) return null
        return name
    }

    companion object {
        // 编目摘要行 + digest（L1 目录注入的「变化才重发」判据；sha256 十六进制）
        fun catalogDigest(summaries: List<SkillSummary>): String {
            val md = MessageDigest.getInstance("SHA-256")
            summaries.sortedBy { it.name }.forEach {
                md.update("${it.name}\u0000${it.description}\u0000".toByteArray(Charsets.UTF_8))
            }
            return md.digest().joinToString("") { "%02x".format(it) }
        }
    }
}

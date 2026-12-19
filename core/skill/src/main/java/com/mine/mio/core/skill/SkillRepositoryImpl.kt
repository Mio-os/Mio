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
        val resource = skillResource(name) ?: return@withContext false
        if (resource.isDirectory) resource.deleteRecursively() else resource.delete()
    }

    override suspend fun tree(name: String, relPath: String): List<SkillFileEntry>? = withContext(Dispatchers.IO) {
        lastError = null
        val base = resolve(name, relPath) ?: return@withContext null
        if (base.isFile && relPath.isBlank()) return@withContext listOf(
            SkillFileEntry(SkillFrontmatter.FILE_NAME, SkillFrontmatter.FILE_NAME, false, base.length()),
        )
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
        val file = resolve(name, relPath) ?: return@withContext null
        if (!file.isFile) {
            lastError = "文件不存在"
            return@withContext null
        }
        when (val result = readUtf8Bounded(file, readMaxBytes)) {
            is BoundedReadResult.Ok -> result.text
            is BoundedReadResult.Fail -> {
                lastError = if (result.error == BoundedReadError.TOO_LARGE) {
                    "文件超过 1MB，不支持在线编辑"
                } else {
                    "读取文件失败"
                }
                null
            }
        }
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

    // 两种技能形态共享资源定位与根归属校验；平铺文件在公共 API 中呈现为仅含 SKILL.md 的技能根。
    private fun skillResource(name: String): File? {
        val safeName = sanitizeName(name) ?: run {
            lastError = "技能名非法"
            return null
        }
        val root = runCatching { skillsDir.canonicalFile }.getOrNull() ?: return null
        val directory = File(root, safeName).takeIf { it.isDirectory }
        val candidate = directory ?: File(root, "$safeName.md")
        val resource = runCatching { candidate.canonicalFile }.getOrNull() ?: return null
        if (!resource.path.startsWith(root.path + File.separator)) {
            lastError = "路径越界"
            return null
        }
        return resource.takeIf { if (directory != null) it.isDirectory else it.isFile }
    }

    // 技能内路径解析：canonical 前缀守卫（防 ../ 越界逃逸）；allowMissing = 目标可不存在（新建用）
    private fun resolve(name: String, relPath: String, allowMissing: Boolean = false): File? {
        val dir = skillResource(name) ?: run {
            if (lastError == null) lastError = "技能不存在"
            return null
        }
        val rel = relPath.trim().replace('\\', '/')
        if (rel.startsWith("/") || rel.startsWith("..")) {
            lastError = "路径非法"
            return null
        }
        if (dir.isFile) {
            if (rel.isEmpty() || rel == SkillFrontmatter.FILE_NAME) return dir
            lastError = "平铺技能仅包含 SKILL.md"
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
            (readUtf8Bounded(skillMd, readMaxBytes) as? BoundedReadResult.Ok)?.text?.let {
                runCatching { SkillFrontmatter.parse(it) }.getOrNull()
            }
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
        val text = (readUtf8Bounded(file, readMaxBytes) as? BoundedReadResult.Ok)?.text ?: return null
        val parsed = runCatching { SkillFrontmatter.parse(text) }.getOrNull() ?: return null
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

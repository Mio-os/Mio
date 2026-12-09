package com.mine.mio.core.repository

import com.mine.mio.core.database.dao.AssistantDao
import com.mine.mio.core.domain.MaintenanceGate
import com.mine.mio.core.domain.attachment.AttachmentPaths
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File

// 硬连接私密图片实时清理器：仅删除归属 filesDir/avatars 与 filesDir/backgrounds 且已无任何助手/用户资料/外观背景引用的旧文件。
// 绝不触碰外部目录或软引用资产。
class PrivateImageCleaner(
    private val filesDir: File,
    private val assistantDao: AssistantDao,
    private val userAvatarProvider: () -> String,
    private val backgroundPathsProvider: () -> Collection<String> = { emptyList() },
) {
    suspend fun deleteIfUnreferenced(vararg candidatePaths: String) {
        if (MaintenanceGate.isActive()) return
        val targets = candidatePaths
            .mapNotNull(::resolveManagedFile)
            .distinctBy { it.canonicalPath }
        if (targets.isEmpty()) return

        val referenced = referencedCanonicalPaths()
        withContext(Dispatchers.IO) {
            targets.forEach { file ->
                if (file.exists() && file.isFile && file.canonicalPath !in referenced) {
                    runCatching { file.delete() }
                }
            }
        }
    }

    suspend fun referencedCanonicalPaths(): Set<String> {
        val result = HashSet<String>()
        assistantDao.getAll().forEach { row ->
            resolveManagedFile(row.avatar)?.let { result.add(it.canonicalPath) }
        }
        backgroundPathsProvider().forEach { bg ->
            resolveManagedFile(bg)?.let { result.add(it.canonicalPath) }
        }
        resolveManagedFile(userAvatarProvider())?.let { result.add(it.canonicalPath) }
        return result
    }

    internal fun resolveManagedFile(rawPath: String?): File? {
        val trimmed = rawPath?.trim().orEmpty()
        if (trimmed.isEmpty()) return null
        val local = AttachmentPaths.localPathOf(trimmed) ?: trimmed
        val file = runCatching { File(local).canonicalFile }.getOrNull() ?: return null
        val avatarsRoot = runCatching { File(filesDir, AVATARS_DIR).canonicalPath + File.separator }.getOrNull() ?: return null
        val bgRoot = runCatching { File(filesDir, BACKGROUNDS_DIR).canonicalPath + File.separator }.getOrNull() ?: return null
        return file.takeIf { it.path.startsWith(avatarsRoot) || it.path.startsWith(bgRoot) }
    }

    companion object {
        const val AVATARS_DIR = "avatars"
        const val BACKGROUNDS_DIR = "backgrounds"
    }
}

package com.mine.mio.core.pets.pack

import com.mine.mio.core.model.log.MineLog
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.io.InputStream
import java.util.UUID

/**
 * 纯 JVM 桌宠动画包文件仓库：
 * - 统一管理内置默认宠条目与用户导入目录（ZIP 解压、清单校验、列举与删除）；
 * - Android 与桌面 JVM 宿主各自只提供图片校验与解码器。
 */
class PetPackFileRepository(private val root: File) {
    val builtInEntries: List<PetPackEntry> = listOf(
        PetPackEntry(BuiltInPackPath, BuiltInPackName, builtIn = true, clipCount = PetClipId.entries.size),
        PetPackEntry(BuiltInNeonCatPath, BuiltInNeonCatName, builtIn = true, clipCount = PetClipId.entries.size),
        PetPackEntry(BuiltInGhostCatPath, BuiltInGhostCatName, builtIn = true, clipCount = PetClipId.entries.size),
    )

    val builtInEntry: PetPackEntry get() = builtInEntries.first()

    fun isBuiltInPath(path: String?): Boolean =
        path == null || builtInEntries.any { it.path == path }

    suspend fun installed(): List<PetPackEntry> = withContext(Dispatchers.IO) {
        val packRoot = root.canonicalFile
        val external = packRoot.listFiles().orEmpty()
            .filter { it.isDirectory && !it.name.startsWith('.') }
            .mapNotNull { dir -> scanPackDir(packRoot, dir) }
            .sortedWith(compareBy(PetPackEntry::name, PetPackEntry::path))
        builtInEntries + external
    }

    fun resolveDescriptor(path: String?): File? {
        if (isBuiltInPath(path)) return null
        val packRoot = root.canonicalFile
        val file = File(packRoot, requireNotNull(path)).canonicalFile
        return file.takeIf { it.toPath().startsWith(packRoot.toPath()) && it.isFile }
    }

    suspend fun installArchive(
        input: InputStream,
        verifyImages: (packDir: File, manifest: PetPackManifest) -> Unit = { _, _ -> },
    ): String = withContext(Dispatchers.IO) {
        val id = UUID.randomUUID().toString()
        val staging = File(root, ".$id")
        check(staging.mkdirs()) { "无法创建动画包目录" }
        try {
            val selected = input.use { extractPetPackArchive(it, staging) }
            val manifestFile = File(staging, selected)
            val manifest = parsePetPackDescriptor(manifestFile, verifyFiles = true)
            verifyImages(requireNotNull(manifestFile.parentFile), manifest)
            check(staging.renameTo(File(root, id))) { "无法安装动画包" }
            "$id/$selected"
        } finally {
            if (staging.exists()) staging.deleteRecursively()
        }
    }

    suspend fun delete(entry: PetPackEntry) = withContext(Dispatchers.IO) {
        require(!entry.builtIn) { "内置动画包不可删除" }
        val directory = root.canonicalFile
        val target = File(directory, entry.id).canonicalFile
        require(target.parentFile == directory && target.isDirectory) { "动画包目录无效" }
        check(target.deleteRecursively()) { "无法删除动画包" }
    }

    private fun scanPackDir(packRoot: File, dir: File): PetPackEntry? = try {
        val descriptors = dir.walkTopDown().filter { file ->
            file.isFile && (file.name == ManifestFileName || file.name == CodexManifestFileName) &&
                !file.relativeTo(dir).invariantSeparatorsPath.startsWith("__MACOSX/")
        }.toList()
        val manifestFile = descriptors.firstOrNull { it.name == ManifestFileName }
            ?: descriptors.singleOrNull { it.name == CodexManifestFileName }
            ?: return null
        val manifest = parsePetPackDescriptor(manifestFile, verifyFiles = true)
        val path = manifestFile.relativeTo(packRoot).invariantSeparatorsPath
        PetPackEntry(path, manifest.name, builtIn = false, clipCount = manifest.clips.size)
    } catch (e: Exception) {
        MineLog.w("Pets", "无法读取已导入的桌宠动画包", e)
        null
    }
}

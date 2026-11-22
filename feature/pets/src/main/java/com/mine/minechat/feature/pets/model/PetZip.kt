package com.mine.minechat.feature.pets.model

import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import java.io.File
import java.io.InputStream
import java.util.zip.ZipInputStream

internal suspend fun extractPetArchive(
    input: InputStream,
    staging: File,
    maxBytes: Long = MaxArchiveBytes,
): String {
    val root = staging.canonicalFile
    val seen = HashSet<String>()
    var manifestPath: String? = null
    var extracted = 0L
    ZipInputStream(input.buffered()).use { zip ->
        val buffer = ByteArray(DEFAULT_BUFFER_SIZE)
        while (true) {
            currentCoroutineContext().ensureActive()
            val entry = zip.nextEntry ?: break
            val path = entry.name
            require(path.isNotBlank() && !path.startsWith('/') && '\\' !in path && ':' !in path) { "ZIP 路径无效" }
            val relative = path.trimEnd('/')
            require(relative.split('/').none { it.isBlank() || it == "." || it == ".." }) { "ZIP 路径无效" }
            val file = File(root, relative).canonicalFile
            require(file.toPath().startsWith(root.toPath()) && seen.add(relative.lowercase())) { "ZIP 路径重复或越界" }
            require(seen.size <= MaxArchiveEntries) { "ZIP 内文件过多" }
            if (entry.isDirectory) {
                require(file.isDirectory || file.mkdirs()) { "ZIP 内文件与目录重名" }
                require(zip.read() == -1) { "ZIP 目录条目包含文件内容" }
            } else {
                file.parentFile?.mkdirs()
                require(!file.exists()) { "ZIP 内文件重名" }
                file.outputStream().buffered().use { out ->
                    while (true) {
                        currentCoroutineContext().ensureActive()
                        val count = zip.read(buffer)
                        if (count < 0) break
                        extracted += count
                        require(extracted <= maxBytes) { "ZIP 解压后超过大小限制" }
                        out.write(buffer, 0, count)
                    }
                }
                if (file.name.endsWith(".model3.json") && !relative.startsWith("__MACOSX/")) {
                    require(manifestPath == null) { "ZIP 中请只放一个 Live2D 模型" }
                    manifestPath = relative
                }
            }
            zip.closeEntry()
        }
    }
    return requireNotNull(manifestPath) { "ZIP 中找不到 .model3.json" }
}

private const val MaxArchiveEntries = 1024
private const val MaxArchiveBytes = 256L * 1024 * 1024

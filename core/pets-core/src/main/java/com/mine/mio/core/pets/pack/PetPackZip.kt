package com.mine.mio.core.pets.pack

import java.io.File
import java.io.InputStream
import java.util.zip.ZipInputStream

fun extractPetPackArchive(input: InputStream, targetDir: File): String {
    val root = targetDir.canonicalFile
    var entryCount = 0
    var totalBytes = 0L
    var mioManifestPath: String? = null
    var codexManifestPath: String? = null
    val buffer = ByteArray(CopyBufferSize)

    ZipInputStream(input).use { zip ->
        while (true) {
            val entry = zip.nextEntry ?: break
            val normalized = entry.name.replace('\\', '/').trimStart('/')
            if (normalized.isEmpty() || normalized.startsWith("__MACOSX/")) {
                zip.closeEntry()
                continue
            }
            entryCount++
            require(entryCount <= MaxPackEntries) { "动画包文件数量超过上限（$MaxPackEntries）" }

            val segments = normalized.trimEnd('/').split('/')
            require(segments.none { it == ".." || it.contains(':') }) { "动画包包含非法路径" }

            val output = File(root, normalized).canonicalFile
            require(output.toPath().startsWith(root.toPath())) { "动画包路径越界" }

            if (entry.isDirectory) {
                output.mkdirs()
            } else {
                output.parentFile?.mkdirs()
                output.outputStream().use { out ->
                    while (true) {
                        val read = zip.read(buffer)
                        if (read <= 0) break
                        totalBytes += read
                        require(totalBytes <= MaxPackBytes) { "动画包解压体积超过 64 MiB 上限" }
                        out.write(buffer, 0, read)
                    }
                }
                when (output.name) {
                    ManifestFileName -> {
                        require(mioManifestPath == null) { "ZIP 中请只放一个 $ManifestFileName" }
                        mioManifestPath = output.relativeTo(root).invariantSeparatorsPath
                    }
                    CodexManifestFileName -> {
                        require(codexManifestPath == null) { "ZIP 中请只放一个 $CodexManifestFileName" }
                        codexManifestPath = output.relativeTo(root).invariantSeparatorsPath
                    }
                }
            }
            zip.closeEntry()
        }
    }
    return mioManifestPath
        ?: codexManifestPath
        ?: throw IllegalArgumentException("动画包中未找到 $ManifestFileName 或 $CodexManifestFileName")
}

const val ManifestFileName = "manifest.json"
private const val MaxPackEntries = 512
private const val MaxPackBytes = 64L * 1024L * 1024L
private const val CopyBufferSize = 16 * 1024

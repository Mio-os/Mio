package com.mine.minechat.core.workenv.changes

import com.mine.minechat.core.workenv.filecore.PathGuard
import java.io.File
import java.io.IOException
import java.nio.file.Files
import java.nio.file.LinkOption
import java.nio.file.attribute.BasicFileAttributes

internal class UnsupportedEntry(val rel: String, val reason: String) : IOException("$rel，$reason")
internal class ChangeTree(val root: File, private val store: ChangeStorage, val blobs: File) {
    fun target(path: String): File {
        require(path.isNotEmpty() && !File(path).isAbsolute && path.split('/').none { it in listOf("", ".", "..") })
        PathGuard.firstLink(root, path)?.let { throw UnsupportedEntry(it, "符号链接") }
        return requireNotNull(PathGuard.resolve(root, path)).also { require(it != root.canonicalFile) }
    }

    fun node(path: String, keep: Boolean = false): Version? {
        val file = target(path)
        val attrs = try {
            Files.readAttributes(file.toPath(), BasicFileAttributes::class.java, LinkOption.NOFOLLOW_LINKS)
        } catch (_: java.nio.file.NoSuchFileException) { return null }
        catch (e: java.nio.file.FileSystemException) {
            if (generateSequence(file.parentFile) { it.parentFile }.takeWhile { it != root }.any { it.isFile }) return null
            throw e
        }
        if (attrs.isDirectory) return directory
        if (!attrs.isRegularFile) throw UnsupportedEntry(path, "特殊文件")
        if (multipleLinks(file)) throw UnsupportedEntry(path, "硬链接")
        return store.capture(file.inputStream(), blobs.takeIf { keep }, attrs.size())
    }

    fun snapshot(paths: List<String>, keep: Boolean): Map<String, Version> = buildMap {
        fun visit(path: String) {
            val value = node(path, keep) ?: return
            put(path, value)
            if (value == directory) children(path).forEach { visit("$path/$it") }
        }
        paths.forEach(::visit)
    }

    fun children(path: String): List<String> = target(path).list()?.toList()
        ?: throw IOException("无法读取目录 $path")

    fun missingParents(paths: List<String>): Set<String> = buildSet {
        for (path in paths) {
            var parent = path.substringBeforeLast('/', "")
            while (parent.isNotEmpty() && !target(parent).exists()) {
                add(parent)
                parent = parent.substringBeforeLast('/', "")
            }
        }
    }

    fun put(path: String, version: Version) {
        val file = target(path)
        if (version == directory) {
            if (!file.isDirectory) Files.createDirectory(file.toPath())
            return
        }
        val source = store.blob(blobs, version)
        atomicContent(file, createParents = false) { out ->
            val digest = java.security.MessageDigest.getInstance("SHA-256")
            java.security.DigestInputStream(source.inputStream(), digest).use { it.copyTo(out) }
            check(digest.digest().hex() == version.sha256) { "历史文件损坏：$path" }
        }
    }

    private fun multipleLinks(file: File): Boolean {
        if (System.getProperty("java.vm.name") == "Dalvik") return android.system.Os.lstat(file.path).st_nlink > 1
        return try {
            (Files.getAttribute(file.toPath(), "unix:nlink", LinkOption.NOFOLLOW_LINKS) as Number).toInt() > 1
        } catch (_: UnsupportedOperationException) {
            false
        }
    }
}

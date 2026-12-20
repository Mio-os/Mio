package com.mine.mio.core.model

import java.io.File
import java.nio.file.Files
import java.nio.file.LinkOption
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class SafeFileTreeTest {

    @Test
    fun `deleteTreeNoFollow deletes nested tree without traversing symlinks or junctions`() {
        val root = Files.createTempDirectory("safe-tree-test").toFile()
        try {
            val outside = File(root, "outside").apply { mkdirs() }
            val secret = File(outside, "keep.txt").apply { writeText("do not delete") }

            val target = File(root, "victim").apply { mkdirs() }
            File(target, "inner/a.txt").apply {
                parentFile.mkdirs()
                writeText("ok")
            }
            val link = File(target, "escape_link")
            val linked = runCatching {
                Files.createSymbolicLink(link.toPath(), outside.toPath())
                true
            }.getOrElse {
                // Windows 无开发者模式 symlink 权限时用 mklink /J 建真实 NTFS 目录联接
                val proc = ProcessBuilder("cmd", "/c", "mklink", "/J", link.absolutePath, outside.absolutePath)
                    .redirectErrorStream(true)
                    .start()
                proc.waitFor() == 0
            }

            assertTrue(deleteTreeNoFollow(target))
            assertFalse(Files.exists(target.toPath(), LinkOption.NOFOLLOW_LINKS))
            if (linked) {
                assertTrue(secret.isFile, "outside target behind symlink/junction must survive deleteTreeNoFollow")
            }
        } finally {
            deleteTreeNoFollow(root)
        }
    }
}

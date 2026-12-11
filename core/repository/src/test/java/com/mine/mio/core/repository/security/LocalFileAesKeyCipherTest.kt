package com.mine.mio.core.repository.security

import java.io.File
import java.nio.file.Files
import java.nio.file.attribute.AclFileAttributeView
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNotEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir

class LocalFileAesKeyCipherTest {

    @Test
    fun `encrypts as enc v1 AES-GCM, preserves plaintext fallback, and locks NTFS ACL on Windows`(
        @TempDir tempDir: File,
    ) {
        val keyFile = File(tempDir, "no-backup/api_key.key")
        val cipher = LocalFileAesKeyCipher(keyFile)

        // 历史明文透传 + 空串不变
        assertEquals("", cipher.encrypt(""))
        assertEquals("", cipher.decrypt(""))
        assertEquals("sk-legacy-plain", cipher.decrypt("sk-legacy-plain"))

        // 加密落盘并校验格式与跨实例解回
        val encrypted = cipher.encrypt("sk-win-jvm-secret-88")
        assertTrue(encrypted.startsWith("enc:v1:"), "Unexpected ciphertext: $encrypted")
        assertNotEquals("sk-win-jvm-secret-88", encrypted)
        assertTrue(keyFile.isFile)

        val reopened = LocalFileAesKeyCipher(keyFile)
        assertEquals("sk-win-jvm-secret-88", reopened.decrypt(encrypted))

        // Windows 下校验主密钥文件 NTFS ACL 已收紧为仅当前所有者独占
        val os = System.getProperty("os.name").orEmpty()
        if (os.contains("Windows", ignoreCase = true)) {
            val aclView = Files.getFileAttributeView(keyFile.toPath(), AclFileAttributeView::class.java)
            if (aclView != null) {
                val entries = aclView.acl
                assertEquals(1, entries.size, "Expected owner-only ACL entry, got: $entries")
                assertEquals(aclView.owner, entries.first().principal())
            }
        }
    }
}

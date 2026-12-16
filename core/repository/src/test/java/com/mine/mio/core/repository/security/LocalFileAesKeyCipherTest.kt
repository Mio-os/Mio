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

    @Test
    fun `adopts fallback api_key and protectedKeyLoader while rejecting invalid key lengths`(
        @TempDir tempDir: File,
    ) {
        val rustRawKey = File(tempDir, "no-backup/api_key.key")
        val jvmKey = File(tempDir, "no-backup/keys/provider-api.key")
        val writer = LocalFileAesKeyCipher(rustRawKey)
        val encFromRust = writer.encrypt("vck_rust_to_jvm")

        // 正例 1：JVM 经 fallbackFiles 读取 Rust 裸密钥并解回密文，且续写时不另造冲突密钥
        val readerViaFallback = LocalFileAesKeyCipher(jvmKey, fallbackFiles = listOf(rustRawKey))
        assertEquals("vck_rust_to_jvm", readerViaFallback.decrypt(encFromRust))
        val reEncrypted = readerViaFallback.encrypt("hc_roundtrip")
        assertEquals("hc_roundtrip", writer.decrypt(reEncrypted))

        // 正例 2：经 protectedKeyLoader（如 Windows DPAPI 解封回调）读取 32B 密钥成功解回
        val rawBytes = rustRawKey.readBytes()
        val readerViaProtected = LocalFileAesKeyCipher(
            keyFile = File(tempDir, "isolated/keys/provider-api.key"),
            protectedKeyLoader = { rawBytes },
        )
        assertEquals("vck_rust_to_jvm", readerViaProtected.decrypt(encFromRust))

        // 反例：protectedKeyLoader 返回非法长度（16B）时拒绝采用并安全返回空串
        val readerBadProtected = LocalFileAesKeyCipher(
            keyFile = File(tempDir, "isolated-bad/keys/provider-api.key"),
            protectedKeyLoader = { ByteArray(16) { 0x5A } },
        )
        assertEquals("", readerBadProtected.decrypt(encFromRust))
    }
}

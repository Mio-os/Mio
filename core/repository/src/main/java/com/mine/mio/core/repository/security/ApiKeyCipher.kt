package com.mine.mio.core.repository.security

import com.mine.mio.core.model.log.MineLog
import java.io.File
import java.nio.file.Files
import java.nio.file.attribute.AclEntry
import java.nio.file.attribute.AclEntryPermission
import java.nio.file.attribute.AclEntryType
import java.nio.file.attribute.AclFileAttributeView
import java.nio.file.attribute.PosixFilePermission
import java.security.SecureRandom
import java.util.Base64
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec

// provider.api_key 的落盘编解码缝：Android 实现 = KeystoreApiKeyCipher（core:repository-android），
// 桌面 / 服务器 JVM 实现 = LocalFileAesKeyCipher；只允许密钥走这里，capability_config 里禁止出现密钥。
interface ApiKeyCipher {

    // 明文 → 可落盘串（空串保持空串）
    fun encrypt(plain: String): String

    // 可落盘串 → 明文；密文损坏/密钥失效回空串（调用方按「未配置」处理）
    fun decrypt(stored: String): String
}

// 纯 JVM 本地密钥文件保管库（256-bit AES 主密钥落盘，POSIX 下自动收紧至 0600）；
// 支持 fallbackFiles（如 Rust 生成的 `api_key.key`）与平台保护密钥加载器（如 Windows DPAPI `master.key.dpapi`）。
class LocalSecretKeyVault(
    private val keyFile: File,
    private val fallbackFiles: List<File> = emptyList(),
    private val protectedKeyLoader: (() -> ByteArray?)? = null,
) {
    private val lock = Any()
    private var cachedKey: SecretKey? = null

    fun existing(): SecretKey? = synchronized(lock) {
        cachedKey?.let { return it }
        readValidKeyFile(keyFile)?.let {
            cachedKey = it
            return it
        }
        for (fallback in fallbackFiles) {
            readValidKeyFile(fallback)?.let {
                cachedKey = it
                return it
            }
        }
        val protectedBytes = runCatching { protectedKeyLoader?.invoke() }.getOrNull()
        if (protectedBytes != null && protectedBytes.size == 32) {
            val key = SecretKeySpec(protectedBytes, "AES")
            cachedKey = key
            return key
        }
        null
    }

    fun writableKey(): SecretKey = synchronized(lock) {
        existing()?.let { return it }
        keyFile.parentFile?.mkdirs()
        val key = KeyGenerator.getInstance("AES").apply { init(256) }.generateKey()
        keyFile.writeBytes(key.encoded)
        restrictOwnerOnlyPermissions(keyFile)
        cachedKey = key
        key
    }

    private fun readValidKeyFile(file: File): SecretKey? {
        if (!file.isFile) return null
        val bytes = runCatching { file.readBytes() }.getOrNull() ?: return null
        if (bytes.size != 32) return null
        return SecretKeySpec(bytes, "AES")
    }

    // 跨平台主密钥文件权限收紧：POSIX 走 chmod 0600；Windows NTFS 走 AclFileAttributeView 仅授予当前文件所有者读写权。
    private fun restrictOwnerOnlyPermissions(file: File) {
        val path = file.toPath()
        val posixApplied = runCatching {
            Files.setPosixFilePermissions(
                path,
                setOf(PosixFilePermission.OWNER_READ, PosixFilePermission.OWNER_WRITE),
            )
            true
        }.getOrDefault(false)
        if (posixApplied) return

        runCatching {
            val aclView = Files.getFileAttributeView(path, AclFileAttributeView::class.java) ?: return@runCatching
            val owner = aclView.owner ?: return@runCatching
            val ownerEntry = AclEntry.newBuilder()
                .setType(AclEntryType.ALLOW)
                .setPrincipal(owner)
                .setPermissions(
                    AclEntryPermission.READ_DATA,
                    AclEntryPermission.WRITE_DATA,
                    AclEntryPermission.APPEND_DATA,
                    AclEntryPermission.READ_ATTRIBUTES,
                    AclEntryPermission.WRITE_ATTRIBUTES,
                    AclEntryPermission.READ_NAMED_ATTRS,
                    AclEntryPermission.WRITE_NAMED_ATTRS,
                    AclEntryPermission.READ_ACL,
                    AclEntryPermission.WRITE_ACL,
                    AclEntryPermission.DELETE,
                    AclEntryPermission.SYNCHRONIZE,
                )
                .build()
            aclView.acl = listOf(ownerEntry)
        }
    }
}

// 纯 JVM AES-256-GCM 字段级加密；落盘格式与 Android KeystoreApiKeyCipher 同为 enc:v1:<base64(iv||ciphertext)>。
class LocalFileAesKeyCipher(
    keyFile: File,
    fallbackFiles: List<File> = emptyList(),
    protectedKeyLoader: (() -> ByteArray?)? = null,
) : ApiKeyCipher {
    private val vault = LocalSecretKeyVault(keyFile, fallbackFiles, protectedKeyLoader)
    private val random = SecureRandom()

    override fun encrypt(plain: String): String {
        if (plain.isEmpty()) return ""
        if (plain.startsWith(PREFIX)) return plain
        return try {
            val iv = ByteArray(IV_SIZE).also(random::nextBytes)
            val cipher = Cipher.getInstance(TRANSFORMATION)
            cipher.init(Cipher.ENCRYPT_MODE, vault.writableKey(), GCMParameterSpec(TAG_BITS, iv))
            val ciphertext = cipher.doFinal(plain.toByteArray(Charsets.UTF_8))
            PREFIX + Base64.getEncoder().encodeToString(iv + ciphertext)
        } catch (e: Exception) {
            MineLog.e(TAG, "API Key 加密失败，已拒绝明文落盘", e)
            throw IllegalStateException("API Key 加密失败，已拒绝明文落盘：${e.message}", e)
        }
    }

    override fun decrypt(stored: String): String {
        if (stored.isEmpty()) return ""
        if (!stored.startsWith(PREFIX)) return stored
        return try {
            val raw = Base64.getDecoder().decode(stored.removePrefix(PREFIX))
            val key = vault.existing() ?: return ""
            if (raw.size <= IV_SIZE) return ""
            val cipher = Cipher.getInstance(TRANSFORMATION)
            cipher.init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(TAG_BITS, raw, 0, IV_SIZE))
            String(cipher.doFinal(raw, IV_SIZE, raw.size - IV_SIZE), Charsets.UTF_8)
        } catch (e: Exception) {
            MineLog.w(TAG, "API Key 解密失败（密钥失效/密文损坏），按未配置处理", e)
            ""
        }
    }

    private companion object {
        const val TAG = "ApiKeyCipher"
        const val PREFIX = "enc:v1:"
        const val TRANSFORMATION = "AES/GCM/NoPadding"
        const val IV_SIZE = 12
        const val TAG_BITS = 128
    }
}

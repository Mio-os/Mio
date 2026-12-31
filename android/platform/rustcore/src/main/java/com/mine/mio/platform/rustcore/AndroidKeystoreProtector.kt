package com.mine.mio.platform.rustcore

import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import com.mine.mio.core.model.log.MineLog
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/**
 * 基于 Android Keystore（TEE 硬件托管 AES-256-GCM）保护 Rust `mio-db` 主密钥。
 */
class AndroidKeystoreProtector(
    private val keyAlias: String = "mio.rust.master_key.v1",
) {
    fun protect(plain: ByteArray): ByteArray {
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.ENCRYPT_MODE, getOrCreateKey())
        return cipher.iv + cipher.doFinal(plain)
    }

    fun unprotect(blob: ByteArray): ByteArray {
        require(blob.size > IV_SIZE) { "Android Keystore 密文长度非法" }
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.DECRYPT_MODE, getOrCreateKey(), GCMParameterSpec(TAG_BITS, blob, 0, IV_SIZE))
        return cipher.doFinal(blob, IV_SIZE, blob.size - IV_SIZE)
    }

    private fun getOrCreateKey(): SecretKey {
        val ks = KeyStore.getInstance(ANDROID_KEYSTORE).apply { load(null) }
        (ks.getKey(keyAlias, null) as? SecretKey)?.let { return it }
        synchronized(LOCK) {
            val again = KeyStore.getInstance(ANDROID_KEYSTORE).apply { load(null) }
            (again.getKey(keyAlias, null) as? SecretKey)?.let { return it }
            val gen = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, ANDROID_KEYSTORE)
            gen.init(
                KeyGenParameterSpec.Builder(
                    keyAlias,
                    KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT,
                )
                    .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                    .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                    .setKeySize(256)
                    .build(),
            )
            return gen.generateKey()
        }
    }

    private companion object {
        const val ANDROID_KEYSTORE = "AndroidKeyStore"
        const val TRANSFORMATION = "AES/GCM/NoPadding"
        const val IV_SIZE = 12
        const val TAG_BITS = 128
        val LOCK = Any()
    }
}

interface AndroidFieldCipher {
    fun encrypt(plain: String): String
    fun decrypt(stored: String): String
}

/**
 * 与 Android JVM `KeystoreApiKeyCipher` 100% 字节级互通的字段加解密器：
 * 共用同一把 Android Keystore 硬件密钥别名 `mio.provider.api_key.v1` 与 `enc:v1:<base64(iv12||ct||tag16)>` 格式，
 * 确保 JVM 与 Rust 双向热切时所有 Provider API Key 与 OAuth 令牌无损互通。
 */
class AndroidSharedKeystoreFieldCipher(
    private val protector: AndroidKeystoreProtector = AndroidKeystoreProtector(keyAlias = SHARED_KEY_ALIAS),
) : AndroidFieldCipher {
    override fun encrypt(plain: String): String {
        if (plain.isEmpty() || plain.startsWith(PREFIX)) return plain
        val sealed = protector.protect(plain.toByteArray(Charsets.UTF_8))
        return PREFIX + Base64.encodeToString(sealed, Base64.NO_WRAP)
    }

    override fun decrypt(stored: String): String {
        if (stored.isEmpty()) return ""
        if (!stored.startsWith(PREFIX)) return stored
        return runCatching {
            val raw = Base64.decode(stored.removePrefix(PREFIX), Base64.NO_WRAP)
            String(protector.unprotect(raw), Charsets.UTF_8)
        }.onFailure { err ->
            MineLog.w(TAG, "Android Keystore 字段解密失败：${err.message}")
        }.getOrDefault("")
    }

    private companion object {
        const val TAG = "AndroidKeystoreCipher"
        const val PREFIX = "enc:v1:"
        const val SHARED_KEY_ALIAS = "mio.provider.api_key.v1"
    }
}

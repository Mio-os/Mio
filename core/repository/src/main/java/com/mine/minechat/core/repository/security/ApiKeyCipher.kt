package com.mine.minechat.core.repository.security

import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import com.mine.minechat.core.model.log.MineLog
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey

/**
 * `provider.api_key` 的落盘编解码缝。
 *
 * 生产实现 = [KeystoreApiKeyCipher]（Android Keystore AES-256-GCM）；单测/无 Android 语境可注入假实现。
 * **只允许 `provider.api_key` 走这里**——`model.capability_config` 里禁止出现任何密钥。
 */
interface ApiKeyCipher {

    /** 明文 → 可落盘串（空串保持空串）。 */
    fun encrypt(plain: String): String

    /** 可落盘串 → 明文；密文损坏/换机 Keystore 失效时回空串（调用方按「未配置」处理）。 */
    fun decrypt(stored: String): String
}

/**
 * Android Keystore 字段级加密（M5）。
 *
 * ## 为什么是 Keystore + AES-GCM
 *
 * - 密钥**不可导出**（TEE/StrongBox 内），`cat` 数据库只能拿到密文；
 * - 不需要用户解锁/生物识别（语音/聊天要在后台跑）⇒ 不设 `setUserAuthenticationRequired`；
 * - GCM 自带完整性校验，密文被改一个字节即解不开（回空串，不吐乱码）。
 *
 * ## 落盘格式
 *
 * `enc:v1:<base64(iv || ciphertext)>`；无前缀 = 旧明文（兼容升级前数据/单测假件，读到原样返回）。
 * 换机恢复备份时 Keystore 密钥不随备份走 ⇒ 解密失败回空串，用户重填即可。
 *
 * ## 失败口径
 *
 * 加密失败**不抛**（否则一次保存直接崩 UI）：落一行 [MineLog.w] 并退回明文——这是可用性优先的
 * 兜底，正常机型不会走到；解密失败回空串 + 日志（不把异常抛进 Provider 流）。
 */
class KeystoreApiKeyCipher : ApiKeyCipher {

    override fun encrypt(plain: String): String {
        if (plain.isEmpty()) return ""
        if (plain.startsWith(PREFIX)) return plain
        return try {
            val cipher = Cipher.getInstance(TRANSFORMATION)
            cipher.init(Cipher.ENCRYPT_MODE, getOrCreateKey())
            val iv = cipher.iv
            val ciphertext = cipher.doFinal(plain.toByteArray(Charsets.UTF_8))
            PREFIX + Base64.encodeToString(iv + ciphertext, Base64.NO_WRAP)
        } catch (e: Exception) {
            MineLog.w(TAG, "API Key 加密失败，退回明文落盘", e)
            plain
        }
    }

    override fun decrypt(stored: String): String {
        if (stored.isEmpty()) return ""
        if (!stored.startsWith(PREFIX)) return stored
        return try {
            val raw = Base64.decode(stored.removePrefix(PREFIX), Base64.NO_WRAP)
            if (raw.size <= IV_SIZE) return ""
            val cipher = Cipher.getInstance(TRANSFORMATION)
            cipher.init(
                Cipher.DECRYPT_MODE,
                getOrCreateKey(),
                javax.crypto.spec.GCMParameterSpec(TAG_BITS, raw, 0, IV_SIZE),
            )
            String(cipher.doFinal(raw, IV_SIZE, raw.size - IV_SIZE), Charsets.UTF_8)
        } catch (e: Exception) {
            MineLog.w(TAG, "API Key 解密失败（换机/密钥失效/密文损坏），按未配置处理", e)
            ""
        }
    }

    private fun getOrCreateKey(): SecretKey {
        val keyStore = KeyStore.getInstance(ANDROID_KEYSTORE).apply { load(null) }
        (keyStore.getKey(KEY_ALIAS, null) as? SecretKey)?.let { return it }
        synchronized(LOCK) {
            val again = KeyStore.getInstance(ANDROID_KEYSTORE).apply { load(null) }
            (again.getKey(KEY_ALIAS, null) as? SecretKey)?.let { return it }
            val generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, ANDROID_KEYSTORE)
            generator.init(
                KeyGenParameterSpec.Builder(
                    KEY_ALIAS,
                    KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT,
                )
                    .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                    .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                    .setKeySize(256)
                    .build(),
            )
            return generator.generateKey()
        }
    }

    private companion object {
        const val TAG = "ApiKeyCipher"
        const val PREFIX = "enc:v1:"
        const val ANDROID_KEYSTORE = "AndroidKeyStore"
        const val KEY_ALIAS = "minechat.provider.api_key.v1"
        const val TRANSFORMATION = "AES/GCM/NoPadding"
        const val IV_SIZE = 12
        const val TAG_BITS = 128
        val LOCK = Any()
    }
}

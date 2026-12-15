package com.mine.mio.core.repository.generation

import com.mine.mio.core.repository.security.ApiKeyCipher
import com.mine.mio.core.repository.security.LocalSecretKeyVault
import java.io.File
import java.security.SecureRandom
import java.util.Base64
import javax.crypto.Cipher
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

class VideoProfileKeys(
    private val existing: () -> SecretKey?,
    private val writableKey: () -> SecretKey,
    private val callerProvidesIv: Boolean = false,
    private val sharedCipher: ApiKeyCipher? = null,
) {
    private val random = SecureRandom()

    fun seal(id: String, plain: String): String {
        if (sharedCipher != null) return sharedCipher.encrypt(plain)
        return Cipher.getInstance(algorithm).run {
            if (callerProvidesIv) {
                val iv = ByteArray(ivSize).also(random::nextBytes)
                init(Cipher.ENCRYPT_MODE, writableKey(), GCMParameterSpec(128, iv))
                updateAAD(id.toByteArray())
                Base64.getEncoder().encodeToString(iv + doFinal(plain.toByteArray()))
            } else {
                init(Cipher.ENCRYPT_MODE, writableKey())
                updateAAD(id.toByteArray())
                check(iv.size == ivSize)
                Base64.getEncoder().encodeToString(iv + doFinal(plain.toByteArray()))
            }
        }
    }

    fun open(id: String, sealed: String): String {
        if (sharedCipher != null && sealed.startsWith(SHARED_PREFIX)) {
            return sharedCipher.decrypt(sealed)
        }
        return try {
            val bytes = Base64.getDecoder().decode(sealed)
            val key = existing()
            if (key == null || bytes.size <= ivSize) "" else Cipher.getInstance(algorithm).run {
                init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(128, bytes, 0, ivSize))
                updateAAD(id.toByteArray())
                doFinal(bytes, ivSize, bytes.size - ivSize).decodeToString()
            }
        } catch (_: java.security.GeneralSecurityException) {
            ""
        } catch (_: IllegalArgumentException) {
            ""
        }
    }

    companion object {
        private const val algorithm = "AES/GCM/NoPadding"
        private const val ivSize = 12
        private const val SHARED_PREFIX = "enc:v1:"

        fun fromFile(keyFile: File, sharedCipher: ApiKeyCipher? = null): VideoProfileKeys {
            val vault = LocalSecretKeyVault(keyFile)
            return VideoProfileKeys(vault::existing, vault::writableKey, callerProvidesIv = true, sharedCipher = sharedCipher)
        }
    }
}

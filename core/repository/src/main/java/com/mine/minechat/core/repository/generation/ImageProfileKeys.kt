package com.mine.minechat.core.repository.generation

import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import java.security.KeyStore
import java.util.Base64
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

private object ImageProfileVault {
    private const val vault = "AndroidKeyStore"
    private const val alias = "minechat.advanced_image.api_key.v1"

    fun existing() = KeyStore.getInstance(vault).apply { load(null) }.getKey(alias, null) as? SecretKey

    @Synchronized fun writableKey(): SecretKey = existing() ?: KeyGenerator.getInstance("AES", vault).run {
        init(KeyGenParameterSpec.Builder(alias, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
            .setBlockModes(KeyProperties.BLOCK_MODE_GCM).setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
            .setKeySize(256).build())
        generateKey()
    }

}

internal class ImageProfileKeys(private val existing: () -> SecretKey? = ImageProfileVault::existing,
    private val writableKey: () -> SecretKey = ImageProfileVault::writableKey) {
    private companion object {
        const val algorithm = "AES/GCM/NoPadding"
        const val ivSize = 12
    }

    fun seal(id: String, plain: String): String = Cipher.getInstance(algorithm).run {
        init(Cipher.ENCRYPT_MODE, writableKey())
        updateAAD(id.toByteArray())
        check(iv.size == ivSize)
        Base64.getEncoder().encodeToString(iv + doFinal(plain.toByteArray()))
    }

    fun open(id: String, sealed: String): String = try {
        val bytes = Base64.getDecoder().decode(sealed)
        val key = existing()
        if (key == null || bytes.size <= ivSize) "" else Cipher.getInstance(algorithm).run {
            init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(128, bytes, 0, ivSize))
            updateAAD(id.toByteArray())
            doFinal(bytes, ivSize, bytes.size - ivSize).decodeToString()
        }
    } catch (_: java.security.GeneralSecurityException) { "" }
      catch (_: IllegalArgumentException) { "" }
}

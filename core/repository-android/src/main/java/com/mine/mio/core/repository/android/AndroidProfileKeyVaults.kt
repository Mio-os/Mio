package com.mine.mio.core.repository.android

import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import com.mine.mio.core.repository.generation.ImageProfileKeys
import com.mine.mio.core.repository.generation.VideoProfileKeys
import java.security.KeyStore
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey

// Android Keystore 图像/视频配置密钥保管库：保持原有 alias 不变，覆盖安装零密钥失效。
internal object AndroidProfileKeyVaults {
    private const val VAULT = "AndroidKeyStore"
    private const val IMAGE_ALIAS = "mio.advanced_image.api_key.v1"
    private const val VIDEO_ALIAS = "mio.video.api_key.v1"

    fun imageProfileKeys(): ImageProfileKeys = ImageProfileKeys(
        existing = { existing(IMAGE_ALIAS) },
        writableKey = { writableKey(IMAGE_ALIAS) },
    )

    fun videoProfileKeys(): VideoProfileKeys = VideoProfileKeys(
        existing = { existing(VIDEO_ALIAS) },
        writableKey = { writableKey(VIDEO_ALIAS) },
    )

    private fun existing(alias: String): SecretKey? =
        KeyStore.getInstance(VAULT).apply { load(null) }.getKey(alias, null) as? SecretKey

    @Synchronized
    private fun writableKey(alias: String): SecretKey = existing(alias) ?: KeyGenerator.getInstance("AES", VAULT).run {
        init(
            KeyGenParameterSpec.Builder(alias, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setKeySize(256)
                .build(),
        )
        generateKey()
    }
}

package com.mine.mio.core.repository

import android.content.Context
import android.util.AtomicFile
import com.mine.mio.core.database.dao.MessagePartDao
import com.mine.mio.core.domain.attachment.ImageBytes
import com.mine.mio.core.domain.repository.MediaRepository
import com.mine.mio.core.domain.repository.MediaSettings
import com.mine.mio.core.domain.repository.ModelRepository
import com.mine.mio.core.domain.repository.ProviderRepository
import com.mine.mio.core.model.Provider
import com.mine.mio.core.network.media.MediaGatewayClient
import com.mine.mio.core.network.media.MediaGatewayClient.Companion.field
import com.mine.mio.core.network.media.R2Signer
import com.mine.mio.core.repository.security.ApiKeyCipher
import java.net.URI
import java.io.File
import java.io.OutputStream
import java.security.MessageDigest
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext
import org.json.JSONObject

internal class MediaRepositoryImpl(
    context: Context,
    private val cipher: ApiKeyCipher,
    messageParts: MessagePartDao,
    providers: ProviderRepository,
    models: ModelRepository,
) : MediaRepository {
    private val client = MediaGatewayClient()
    private val r2 = R2MediaStore()
    private val preferences = context.getSharedPreferences("media_settings", Context.MODE_PRIVATE)
    private val credentials = AtomicFile(File(context.noBackupFilesDir, "media-credentials.json"))
    private val cloud = MediaCloudObjects(client, r2, ::r2Signer, ::connection)
    private val library = MediaImageLibrary(context, messageParts, client, cloud, ::hasStorageCredentials, ::activeStorage)
    private val outbound = MediaOutboundSettings(preferences, providers, models)
    private val mutable = MutableStateFlow(MediaSettings(
        preferences.getString("gateway", "").orEmpty().takeUnless { activeStorage().startsWith("r2-") }.orEmpty(),
        preferences.getBoolean("cloud", false),
        preferences.getString("r2Endpoint", "").orEmpty(), preferences.getString("r2Bucket", "").orEmpty(),
    ))
    override val settings = mutable.asStateFlow()

    override suspend fun connectR2(endpoint: String, bucket: String, accessKey: String, secret: String) =
        withContext(Dispatchers.IO) {
            val name = bucket.trim()
            val host = parseR2EndpointHost(endpoint, name)
            r2.verify(R2Signer(host, name, accessKey.trim(), secret.trim()))
            val storage = "r2-" + mediaHex(MessageDigest.getInstance("SHA-256").digest("$host/$name".toByteArray()))
            synchronized(credentials) {
                saveCredential(storage, JSONObject().put("host", host).put("bucket", name)
                    .put("access", encrypt(accessKey.trim())).put("secret", encrypt(secret.trim())))
                check(preferences.edit().putString("storage", storage).putString("r2Endpoint", "https://$host")
                    .putString("r2Bucket", name).remove("gateway").commit())
                mutable.value = mutable.value.copy(gateway = "", r2Endpoint = "https://$host", r2Bucket = name)
            }
        }

    override suspend fun pair(gateway: String, code: String) = withContext(Dispatchers.IO) {
        val endpoint = client.endpoint(gateway)
        val paired = client.pair(endpoint, code.trim())
        val token = paired.field("token")
        val storage = paired.field("storageId")
        val capabilities = client.capabilities(endpoint, token)
        check(token.isNotEmpty() && validMediaId(storage) && capabilities.field("version") == "1" &&
            capabilities.field("storageId") == storage) { "网关协议不兼容" }
        synchronized(credentials) {
            saveCredential(storage, JSONObject().put("gateway", endpoint).put("token", encrypt(token)))
            check(preferences.edit().putString("gateway", endpoint).putString("storage", storage)
                .remove("r2Endpoint").remove("r2Bucket").commit())
            mutable.value = mutable.value.copy(gateway = endpoint, r2Endpoint = "", r2Bucket = "")
        }
    }

    override suspend fun setCloudOutput(enabled: Boolean) = withContext(Dispatchers.IO) {
        synchronized(credentials) {
            if (enabled) verifyActiveStorage()
            check(preferences.edit().putBoolean("cloud", enabled).commit())
            mutable.value = mutable.value.copy(cloudOutput = enabled)
        }
    }

    override suspend fun testConnection() = withContext(Dispatchers.IO) {
        val storage = activeStorage()
        if (storage.startsWith("r2-")) r2.verify(r2Signer(storage))
        else {
            val (gateway, token) = connection(storage)
            val capabilities = client.capabilities(gateway, token)
            check(capabilities.field("storageId") == storage && capabilities.field("version") == "1") {
                "媒体网关连接无效"
            }
        }
    }

    override suspend fun usesImageUrls(provider: Provider, modelKey: String, wireId: String) =
        withContext(Dispatchers.IO) { outbound.enabled(provider, modelKey, wireId) }

    override suspend fun setImageUrls(provider: Provider, modelKey: String, wireId: String, enabled: Boolean) =
        withContext(Dispatchers.IO) { outbound.set(provider, modelKey, wireId, enabled) }

    override suspend fun storeGeneratedImage(image: ImageBytes, description: String) =
        library.storeGeneratedImage(image, description, settings.value.cloudOutput)
    override suspend fun publishCreation(image: ImageBytes, source: com.mine.mio.core.model.generation.ImageCreationSource) =
        library.storeGeneratedImage(image, source.prompt, settings.value.cloudOutput, source)
    override suspend fun importImage(image: ImageBytes, name: String) = library.importImage(image, name)
    override suspend fun registerImage(reference: String) = library.register(reference)
    override suspend fun retainExistingImages() = library.retainExisting()
    override suspend fun ownsLocalImage(file: File) = library.ownsLocalImage(file)
    override fun observeImageDeleted(reference: String) = library.observeDeleted(reference)
    override suspend fun isImageDeleted(reference: String) = library.isDeleted(reference)
    override suspend fun deleteImages(references: Set<String>) = library.deleteImages(references)
    override suspend fun countReferencingSessions(references: Set<String>) = library.countSessions(references)
    override suspend fun unreferencedImages(references: Set<String>) = library.unreferenced(references)

    override fun images() = library.images()
    override suspend fun savedImageSizes(references: Set<String>) = library.savedImageSizes(references)
    override suspend fun imageInfo(reference: String) = library.imageInfo(reference)
    override fun imageLink(reference: String) = library.imageLink(reference)
    override suspend fun refreshImageLink(reference: String) = library.refreshImageLink(reference)
    override suspend fun outboundImageUrl(reference: String) = library.outboundImageUrl(reference)
    override suspend fun previewUrl(reference: String) = library.previewUrl(reference)
    override suspend fun localCopy(reference: String) = library.localCopy(reference)
    override suspend fun saveLocal(reference: String) = library.saveLocal(reference)
    override suspend fun restoreOriginal(reference: String, image: ImageBytes) = library.restoreOriginal(reference, image)
    override fun observeImageStorage() = library.observeImageStorage()
    override suspend fun exportBase64(reference: String, destination: OutputStream) =
        library.exportBase64(reference, destination)

    private fun verifyActiveStorage() {
        val storage = activeStorage()
        if (storage.startsWith("r2-")) r2Signer(storage) else connection(storage)
    }

    private fun r2Signer(storage: String): R2Signer = synchronized(credentials) {
        val record = loadCredentials().optJSONObject(storage) ?: error("请重新连接此 R2 桶")
        R2Signer(record.getString("host"), record.getString("bucket"),
            cipher.decrypt(record.getString("access")), cipher.decrypt(record.getString("secret")))
    }

    private fun encrypt(secret: String): String = cipher.encrypt(secret).also {
        check(it.isNotBlank() && it != secret) { "无法安全保存媒体凭据" }
    }

    private fun saveCredential(storage: String, record: JSONObject) {
        val stored = loadCredentials().put(storage, record)
        val output = credentials.startWrite()
        try {
            output.write(stored.toString().toByteArray())
            credentials.finishWrite(output)
        } catch (failure: Exception) {
            credentials.failWrite(output)
            throw failure
        }
    }

    private fun activeStorage() = preferences.getString("storage", "").orEmpty()

    private fun hasStorageCredentials(storage: String): Boolean = synchronized(credentials) {
        loadCredentials().has(storage)
    }

    private fun connection(storage: String): Pair<String, String> = synchronized(credentials) {
        val record = loadCredentials().optJSONObject(storage) ?: error("请先配对媒体网关")
        val token = cipher.decrypt(record.getString("token"))
        check(token.isNotBlank()) { "请重新配对媒体网关" }
        record.getString("gateway") to token
    }

    private fun loadCredentials(): JSONObject =
        if (credentials.baseFile.exists()) JSONObject(String(credentials.readFully(), Charsets.UTF_8)) else JSONObject()

}

// 规范化并校验 R2 S3 API Endpoint：自动补齐 https://，允许控制台复制自带的 /<桶名> 尾部路径。
internal fun parseR2EndpointHost(endpoint: String, bucket: String): String {
    val trimmed = endpoint.trim()
    require(trimmed.isNotEmpty()) { "请输入 R2 S3 API Endpoint" }
    val withScheme = if ("://" in trimmed) trimmed else "https://$trimmed"
    val url = runCatching { URI(withScheme) }.getOrElse {
        throw IllegalArgumentException("R2 Endpoint 格式无效")
    }
    require(url.scheme?.equals("https", ignoreCase = true) == true) { "R2 Endpoint 必须使用 https://" }
    require(url.userInfo == null && url.port == -1 && url.rawQuery == null && url.rawFragment == null) {
        "R2 Endpoint 不能包含端口或查询参数"
    }
    val host = url.host?.lowercase().orEmpty()
    require(host.isNotEmpty()) { "请输入 R2 S3 API Endpoint" }
    val path = url.path.orEmpty().trim('/')
    require(path.isEmpty() || path == bucket) { "Endpoint 路径 /$path 与桶名 $bucket 不一致" }
    return host
}

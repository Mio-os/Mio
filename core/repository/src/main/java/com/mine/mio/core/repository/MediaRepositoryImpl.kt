package com.mine.mio.core.repository

import com.mine.mio.core.database.dao.MessagePartDao
import com.mine.mio.core.datastore.SyncMirrorPrefs
import com.mine.mio.core.domain.attachment.ImageBytes
import com.mine.mio.core.domain.repository.MediaRepository
import com.mine.mio.core.domain.repository.MediaSettings
import com.mine.mio.core.domain.repository.ModelRepository
import com.mine.mio.core.domain.repository.ProviderRepository
import com.mine.mio.core.model.Provider
import com.mine.mio.core.network.media.MediaGatewayClient
import com.mine.mio.core.network.media.R2Signer
import com.mine.mio.core.repository.security.ApiKeyCipher
import com.mine.mio.core.repository.util.AtomicFileIo
import com.mine.mio.core.repository.util.ImageBoundsDecoder
import com.mine.mio.core.repository.util.MediaContentReader
import com.mine.mio.core.repository.util.NoOpImageBoundsDecoder
import com.mine.mio.core.repository.util.NoOpMediaContentReader
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import java.io.File
import java.io.OutputStream
import java.net.URI
import java.security.MessageDigest

internal class MediaRepositoryImpl(
    filesDir: File,
    noBackupDir: File,
    private val prefs: SyncMirrorPrefs,
    private val cipher: ApiKeyCipher,
    messageParts: MessagePartDao,
    providers: ProviderRepository,
    models: ModelRepository,
    contentReader: MediaContentReader = NoOpMediaContentReader,
    boundsDecoder: ImageBoundsDecoder = NoOpImageBoundsDecoder,
) : MediaRepository {
    private val prefsFile = MediaOutboundSettings.MEDIA_SETTINGS_PREFS
    private val client = MediaGatewayClient()
    private val r2 = R2MediaStore()
    private val credentialsLock = Any()
    private val credentialsFile = File(noBackupDir, "media-credentials.json")
    private val cloud = MediaCloudObjects(r2, ::r2Signer)
    private val library = MediaImageLibrary(
        filesDir = filesDir,
        noBackupDir = noBackupDir,
        messageParts = messageParts,
        client = client,
        cloud = cloud,
        hasStorageCredentials = ::hasStorageCredentials,
        contentReader = contentReader,
        boundsDecoder = boundsDecoder,
        activeStorage = ::activeStorage,
    )
    private val outbound = MediaOutboundSettings(prefs, providers, models, prefsFile)
    private val mutable = MutableStateFlow(MediaSettings(
        cloudOutput = prefs.getBoolean(prefsFile, "cloud", false),
        r2Endpoint = prefs.getString(prefsFile, "r2Endpoint", "").orEmpty(),
        r2Bucket = prefs.getString(prefsFile, "r2Bucket", "").orEmpty(),
    ))
    override val settings = mutable.asStateFlow()

    override suspend fun connectR2(endpoint: String, bucket: String, accessKey: String, secret: String) =
        withContext(Dispatchers.IO) {
            val name = bucket.trim()
            val host = parseR2EndpointHost(endpoint, name)
            r2.verify(R2Signer(host, name, accessKey.trim(), secret.trim()))
            val storage = "r2-" + mediaHex(MessageDigest.getInstance("SHA-256").digest("$host/$name".toByteArray()))
            synchronized(credentialsLock) {
                saveCredential(storage, buildJsonObject {
                    put("host", host)
                    put("bucket", name)
                    put("access", encrypt(accessKey.trim()))
                    put("secret", encrypt(secret.trim()))
                })
                check(prefs.edit(prefsFile, commit = true) {
                    putString("storage", storage)
                    putString("r2Endpoint", "https://$host")
                    putString("r2Bucket", name)
                    remove("gateway")
                })
                mutable.value = mutable.value.copy(r2Endpoint = "https://$host", r2Bucket = name)
            }
        }

    override suspend fun setCloudOutput(enabled: Boolean) = withContext(Dispatchers.IO) {
        synchronized(credentialsLock) {
            if (enabled) verifyActiveStorage()
            check(prefs.edit(prefsFile, commit = true) { putBoolean("cloud", enabled) })
            mutable.value = mutable.value.copy(cloudOutput = enabled)
        }
    }

    override suspend fun testConnection() = withContext(Dispatchers.IO) {
        val storage = activeStorage()
        require(storage.startsWith("r2-")) { "请先连接 Cloudflare R2" }
        r2.verify(r2Signer(storage))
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
        require(storage.startsWith("r2-")) { "请先连接 Cloudflare R2" }
        r2Signer(storage)
    }

    private fun r2Signer(storage: String): R2Signer = synchronized(credentialsLock) {
        val record = (loadCredentials()[storage] as? JsonObject) ?: error("请重新连接此 R2 桶")
        R2Signer(
            record.getValue("host").jsonPrimitive.content,
            record.getValue("bucket").jsonPrimitive.content,
            cipher.decrypt(record.getValue("access").jsonPrimitive.content),
            cipher.decrypt(record.getValue("secret").jsonPrimitive.content),
        )
    }

    private fun encrypt(secret: String): String = cipher.encrypt(secret).also {
        check(it.isNotBlank() && it != secret) { "无法安全保存媒体凭据" }
    }

    private fun saveCredential(storage: String, record: JsonObject) {
        val stored = loadCredentials().toMutableMap()
        stored[storage] = record
        AtomicFileIo.writeText(credentialsFile, JsonObject(stored).toString())
    }

    private fun activeStorage() = prefs.getString(prefsFile, "storage", "").orEmpty()

    private fun hasStorageCredentials(storage: String): Boolean = synchronized(credentialsLock) {
        storage.startsWith("r2-") && storage in loadCredentials()
    }

    private fun loadCredentials(): JsonObject {
        val raw = AtomicFileIo.readTextOrNull(credentialsFile) ?: return JsonObject(emptyMap())
        return Json.parseToJsonElement(raw).jsonObject
    }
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

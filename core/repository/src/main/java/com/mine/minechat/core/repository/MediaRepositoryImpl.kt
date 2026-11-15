package com.mine.minechat.core.repository

import android.content.Context
import android.util.AtomicFile
import com.mine.minechat.core.domain.attachment.AttachmentPaths
import com.mine.minechat.core.domain.attachment.ImageBytes
import com.mine.minechat.core.domain.attachment.filekind.FileKind
import com.mine.minechat.core.domain.attachment.filekind.FileMagic
import com.mine.minechat.core.domain.attachment.writeMediaBase64
import com.mine.minechat.core.domain.repository.AttachmentRepository
import com.mine.minechat.core.domain.repository.MediaReferencePrefix
import com.mine.minechat.core.domain.repository.MediaRepository
import com.mine.minechat.core.domain.repository.MediaSettings
import com.mine.minechat.core.network.media.MediaGatewayClient
import com.mine.minechat.core.network.media.MediaGatewayClient.Companion.field
import com.mine.minechat.core.network.media.R2Signer
import com.mine.minechat.core.repository.security.ApiKeyCipher
import java.net.URI
import java.io.File
import java.io.OutputStream
import java.security.MessageDigest
import java.util.UUID
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext
import org.json.JSONObject

internal class MediaRepositoryImpl(context: Context, private val cipher: ApiKeyCipher) : MediaRepository {
    private val client = MediaGatewayClient()
    private val r2 = R2MediaStore(context.cacheDir)
    private val preferences = context.getSharedPreferences("media_settings", Context.MODE_PRIVATE)
    private val credentials = AtomicFile(File(context.noBackupFilesDir, "media-credentials.json"))
    private val saved = File(File(context.filesDir, AttachmentRepository.UploadDirName), "media")
    private val mutable = MutableStateFlow(MediaSettings(
        preferences.getString("gateway", "").orEmpty(), preferences.getBoolean("cloud", false),
        preferences.getString("outboundEndpoint", "").orEmpty(), preferences.getString("outboundModel", "").orEmpty(),
        preferences.getString("r2Endpoint", "").orEmpty(), preferences.getString("r2Bucket", "").orEmpty(),
    ))
    override val settings = mutable.asStateFlow()

    override suspend fun connectR2(endpoint: String, bucket: String, accessKey: String, secret: String) =
        withContext(Dispatchers.IO) {
            val url = URI(endpoint.trim())
            require(url.scheme == "https" && url.userInfo == null && url.port == -1 &&
                url.rawQuery == null && url.rawFragment == null && url.path in listOf("", "/")) { "请输入 R2 S3 API Endpoint" }
            val host = requireNotNull(url.host).lowercase()
            val name = bucket.trim()
            r2.verify(host, name, accessKey.trim(), secret.trim())
            val storage = "r2-" + MessageDigest.getInstance("SHA-256").digest("$host/$name".toByteArray()).hex()
            synchronized(credentials) {
                saveCredential(storage, JSONObject().put("host", host).put("bucket", name)
                    .put("access", encrypt(accessKey.trim())).put("secret", encrypt(secret.trim())))
                check(preferences.edit().putString("storage", storage).putString("r2Endpoint", "https://$host")
                    .putString("r2Bucket", name).commit())
                mutable.value = mutable.value.copy(r2Endpoint = "https://$host", r2Bucket = name)
            }
        }

    override suspend fun pair(gateway: String, code: String) = withContext(Dispatchers.IO) {
        val endpoint = client.endpoint(gateway)
        val paired = client.pair(endpoint, code.trim())
        val token = paired.field("token")
        val storage = paired.field("storageId")
        val capabilities = client.capabilities(endpoint, token)
        check(token.isNotEmpty() && validId(storage) && capabilities.field("version") == "1" &&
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

    override suspend fun setOutbound(endpoint: String, model: String) = withContext(Dispatchers.IO) {
        val target = endpoint.trim().removeSuffix("/")
        val wire = model.trim()
        require(target.isBlank() == wire.isBlank()) { "请同时填写提供商端点与模型请求名" }
        if (target.isNotBlank()) {
            client.endpoint(target)
            verifyActiveStorage()
        }
        synchronized(credentials) {
            check(preferences.edit().putString("outboundEndpoint", target).putString("outboundModel", wire).commit())
            mutable.value = mutable.value.copy(outboundEndpoint = target, outboundModel = wire)
        }
    }

    override suspend fun outboundImageUrl(reference: String): String = withContext(Dispatchers.IO) {
        if (reference.startsWith(MediaReferencePrefix)) {
            val (storage, id) = ids(reference)
            if (storage.startsWith("r2-")) return@withContext r2.originalUrl(r2Signer(storage), id, outbound = true)
            val (gateway, token) = connection(storage)
            return@withContext client.lease(gateway, token, id, "outbound").field("url").https()
        }
        val image = AttachmentPaths.localPathOf(reference)?.let(::File)
            ?: error("仅支持发送本机图片或已配对存储中的图片")
        val size = image.length()
        require(size in 1..MediaGatewayClient.MaxImageBytes) { "图片为空或体积超限" }
        val sha = MessageDigest.getInstance("SHA-256")
        image.inputStream().use { stream ->
            val buffer = ByteArray(DEFAULT_BUFFER_SIZE)
            var total = 0L
            while (true) {
                val count = stream.read(buffer)
                if (count < 0) break
                total += count
                check(total <= MediaGatewayClient.MaxImageBytes) { "图片体积超限" }
                sha.update(buffer, 0, count)
            }
            check(total == size) { "图片已更改，请重新选取" }
        }
        val digest = sha.digest().hex()
        val storage = activeStorage()
        if (storage.startsWith("r2-")) return@withContext r2.putOutbound(r2Signer(storage), digest, image)
        val (gateway, token) = connection(storage)
        val reservation = client.reserve(gateway, token, UUID.randomUUID().toString(), digest, size, "outbound")
        val asset = if (reservation.field("assetId").isNotEmpty()) reservation else
            client.upload(gateway, token, reservation.field("uploadId"), image)
        check(asset.field("sha256") == digest && asset.field("size") == size.toString()) { "网关媒体校验失败" }
        client.lease(gateway, token, asset.field("assetId"), "outbound").field("url").https()
    }

    override suspend fun storeCloudImage(image: ImageBytes): String = withContext(Dispatchers.IO) {
        val storage = activeStorage()
        if (storage.startsWith("r2-")) {
            val hash = r2.putOriginal(r2Signer(storage), image)
            return@withContext "$MediaReferencePrefix$storage/$hash"
        }
        val (gateway, token) = connection(storage)
        val reservation = client.reserve(gateway, token, UUID.randomUUID().toString(), null, null, "original")
        val digest = MessageDigest.getInstance("SHA-256")
        val asset = client.upload(gateway, token, reservation.field("uploadId"), ImageBytes { destination ->
            image.writeTo(java.security.DigestOutputStream(destination, digest))
        })
        val id = asset.field("assetId")
        check(validId(id) && asset.field("sha256") == digest.digest().hex()) { "网关媒体校验失败" }
        val reference = "$MediaReferencePrefix$storage/$id"
        client.bind(gateway, token, id, reference)
        reference
    }

    override suspend fun previewUrl(reference: String): String = withContext(Dispatchers.IO) {
        val (storage, id) = ids(reference)
        if (storage.startsWith("r2-")) return@withContext r2.originalUrl(r2Signer(storage), id, outbound = false)
        val (gateway, token) = connection(storage)
        client.lease(gateway, token, id, "preview").field("url").https()
    }

    override suspend fun localCopy(reference: String): File? = withContext(Dispatchers.IO) {
        val (storage, asset) = ids(reference)
        val index = File(saved, ".$storage-$asset")
        if (!index.isFile) return@withContext null
        val name = index.readText()
        if (!Regex("[a-f0-9]{64}\\.(png|jpg|gif|webp)").matches(name)) return@withContext null
        File(saved, name).takeIf(File::isFile)
    }

    override suspend fun saveLocal(reference: String): File = withContext(Dispatchers.IO) {
        localCopy(reference)?.let { return@withContext it }
        val (storage, asset) = ids(reference)
        val (url, expectedHash, expectedSize) = if (storage.startsWith("r2-")) {
            Triple(r2.originalUrl(r2Signer(storage), asset, outbound = false), asset, null)
        } else {
            val (gateway, token) = connection(storage)
            val lease = client.lease(gateway, token, asset, "preview")
            val size = lease.field("size").toLongOrNull()
            val hash = lease.field("sha256")
            check(hash.matches(Regex("[a-f0-9]{64}")) && size != null &&
                size in 1..MediaGatewayClient.MaxImageBytes) { "网关缺少媒体校验信息" }
            Triple(lease.field("url").https(), hash, size)
        }
        check(saved.isDirectory || saved.mkdirs() || saved.isDirectory) { "无法创建本机媒体目录" }
        val staging = File.createTempFile(".media-", ".tmp", saved)
        try {
            val hash = MessageDigest.getInstance("SHA-256")
            client.read(url) { input ->
                staging.outputStream().use { output ->
                    val buffer = ByteArray(DEFAULT_BUFFER_SIZE)
                    var total = 0L
                    while (true) {
                        val read = input.read(buffer)
                        if (read == -1) break
                        total += read
                        check(total <= MediaGatewayClient.MaxImageBytes) { "图片体积超限" }
                        hash.update(buffer, 0, read)
                        output.write(buffer, 0, read)
                    }
                }
            }
            val mime = FileMagic.sniff(com.mine.minechat.core.domain.attachment.filekind.FileClassifier.readHead(staging, 32))
            check(mime?.kind == FileKind.Image) { "无法识别图片格式" }
            val extension = when (mime?.mime) {
                "image/png" -> "png"
                "image/jpeg" -> "jpg"
                "image/gif" -> "gif"
                "image/webp" -> "webp"
                else -> error("无法识别图片格式")
            }
            val actualHash = hash.digest().hex()
            check(actualHash == expectedHash && (expectedSize == null || staging.length() == expectedSize)) { "下载图片校验失败" }
            val file = File(saved, "$actualHash.$extension")
            val index = AtomicFile(File(saved, ".$storage-$asset"))
            synchronized(saved) {
                check(file.isFile || staging.renameTo(file)) { "无法提交本机原件" }
                val stream = index.startWrite()
                try {
                    stream.write(file.name.toByteArray())
                    index.finishWrite(stream)
                } catch (failure: Exception) {
                    index.failWrite(stream)
                    throw failure
                }
            }
            file
        } finally {
            staging.delete()
        }
    }

    override suspend fun exportBase64(reference: String, destination: OutputStream) = withContext(Dispatchers.IO) {
        val local = localCopy(reference)
        if (local != null) local.inputStream().use { writeMediaBase64(it, destination) }
        else client.read(previewUrl(reference)) { writeMediaBase64(it, destination) }
    }

    private fun String.https() = apply {
        check(startsWith("https://")) { "网关返回了无效的媒体地址" }
    }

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

    private fun connection(storage: String): Pair<String, String> = synchronized(credentials) {
        val record = loadCredentials().optJSONObject(storage) ?: error("请先配对媒体网关")
        val token = cipher.decrypt(record.getString("token"))
        check(token.isNotBlank()) { "请重新配对媒体网关" }
        record.getString("gateway") to token
    }

    private fun loadCredentials(): JSONObject =
        if (credentials.baseFile.exists()) JSONObject(String(credentials.readFully(), Charsets.UTF_8)) else JSONObject()

    private fun ids(reference: String): Pair<String, String> {
        require(reference.startsWith(MediaReferencePrefix)) { "媒体引用无效" }
        val ids = reference.removePrefix(MediaReferencePrefix).split('/')
        require(ids.size == 2 && ids.all(::validId)) { "媒体引用无效" }
        return ids[0] to ids[1]
    }

    private fun validId(value: String) = value.matches(Regex("[a-zA-Z0-9_-]{1,128}"))
    private fun ByteArray.hex() = joinToString("") { "%02x".format(it) }
}

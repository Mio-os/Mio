package com.mine.mio.core.network.media

import java.io.File
import java.io.IOException
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import java.time.Instant
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import java.util.concurrent.TimeUnit
import javax.crypto.Mac
import javax.crypto.spec.SecretKeySpec
import java.security.MessageDigest
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.asRequestBody

class R2Client {
    private val http = OkHttpClient.Builder()
        .followRedirects(false)
        .followSslRedirects(false)
        .retryOnConnectionFailure(false)
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(30, TimeUnit.SECONDS)
        .callTimeout(120, TimeUnit.SECONDS)
        .build()

    fun checkBucket(signer: R2Signer) {
        val url = signer.sign("GET", "", 60, query = mapOf("list-type" to "2", "max-keys" to "1"))
        execute(Request.Builder().url(url).build()) { code ->
            when (code) {
                in 200..299 -> Unit
                403 -> error("R2 鉴权失败（HTTP 403），请检查密钥与桶权限")
                404 -> error("R2 桶不存在（HTTP 404），请检查桶名")
                else -> error("R2 桶连接失败（HTTP $code）")
            }
        }
    }

    fun exists(signer: R2Signer, key: String): Boolean {
        val head = Request.Builder().url(signer.sign("HEAD", key, 60)).head().build()
        return execute(head) { code ->
            when (code) {
                200 -> true
                404 -> false
                else -> error("R2 查询对象失败（HTTP $code）")
            }
        }
    }

    fun putIfAbsent(signer: R2Signer, key: String, file: File, mime: String) {
        if (exists(signer, key)) return
        val headers = mapOf("content-type" to mime, "if-none-match" to "*")
        val put = Request.Builder()
            .url(signer.sign("PUT", key, 300, headers))
            .header("If-None-Match", "*")
            .put(file.asRequestBody(mime.toMediaType()))
            .build()
        execute(put) { code ->
            check(code in 200..299 || code == 412) { "R2 上传失败（HTTP $code）" }
        }
    }

    private fun <T> execute(request: Request, handle: (Int) -> T): T =
        try {
            http.newCall(request).execute().use { handle(it.code) }
        } catch (e: SocketTimeoutException) {
            throw IOException("R2 连接超时，请检查网络", e)
        } catch (e: UnknownHostException) {
            throw IOException("无法解析 R2 域名，请检查 Endpoint 或网络", e)
        } catch (e: IOException) {
            val detail = e.message?.takeIf(String::isNotBlank)
            throw IOException(if (detail != null) "R2 请求连接失败：$detail" else "R2 请求连接失败", e)
        }
}

class R2Signer(host: String, bucket: String, private val accessKey: String, private val secret: String) {
    private val host = host.lowercase().also {
        require(it.matches(Regex("[a-f0-9]{32}(\\.(eu|fedramp|us))?\\.r2\\.cloudflarestorage\\.com"))) {
            "请输入 R2 S3 API Endpoint"
        }
    }
    private val bucket = bucket.also {
        require(it.matches(Regex("[a-z0-9][a-z0-9-]{1,61}[a-z0-9]"))) { "R2 桶名称无效" }
    }

    init {
        require(accessKey.isNotBlank() && secret.isNotBlank()) { "请填写 R2 S3 密钥" }
    }

    fun sign(
        method: String,
        key: String,
        ttlSeconds: Int,
        headers: Map<String, String> = emptyMap(),
        query: Map<String, String> = emptyMap(),
        now: Instant = Instant.now(),
    ): String {
        val path = "/$bucket" + if (key.isEmpty()) "" else "/" + key.split('/').joinToString("/", transform = ::encode)
        val timestamp = Timestamp.format(now)
        val date = timestamp.take(8)
        val scope = "$date/auto/s3/aws4_request"
        val signed = (headers + ("host" to host)).toSortedMap()
        val signedHeaders = signed.keys.joinToString(";")
        val canonicalHeaders = signed.entries.joinToString("") { "${it.key}:${it.value}\n" }
        val parameters = query + mapOf(
            "X-Amz-Algorithm" to "AWS4-HMAC-SHA256",
            "X-Amz-Credential" to "$accessKey/$scope",
            "X-Amz-Date" to timestamp,
            "X-Amz-Expires" to ttlSeconds.toString(),
            "X-Amz-SignedHeaders" to signedHeaders,
        )
        val canonicalQuery = parameters.entries.map { encode(it.key) to encode(it.value) }
            .sortedBy { it.first }.joinToString("&") { "${it.first}=${it.second}" }
        val canonical = "$method\n$path\n$canonicalQuery\n$canonicalHeaders\n$signedHeaders\nUNSIGNED-PAYLOAD"
        val digest = MessageDigest.getInstance("SHA-256").digest(canonical.toByteArray()).hex()
        val material = "AWS4-HMAC-SHA256\n$timestamp\n$scope\n$digest"
        val signingKey = listOf(date, "auto", "s3", "aws4_request")
            .fold("AWS4$secret".toByteArray()) { bytes, part -> hmac(bytes, part) }
        return "https://$host$path?$canonicalQuery&X-Amz-Signature=${hmac(signingKey, material).hex()}"
    }

    private fun hmac(key: ByteArray, value: String): ByteArray = Mac.getInstance("HmacSHA256").run {
        init(SecretKeySpec(key, "HmacSHA256"))
        doFinal(value.toByteArray())
    }

    private fun encode(value: String): String = buildString {
        for (byte in value.toByteArray()) {
            val char = (byte.toInt() and 255).toChar()
            if (char in 'a'..'z' || char in 'A'..'Z' || char in '0'..'9' || char in "-._~") append(char)
            else append('%').append(Hex[char.code ushr 4]).append(Hex[char.code and 15])
        }
    }

    private fun ByteArray.hex() = joinToString("") { "%02x".format(it) }

    private companion object {
        val Timestamp: DateTimeFormatter = DateTimeFormatter.ofPattern("uuuuMMdd'T'HHmmss'Z'", java.util.Locale.ROOT)
            .withZone(ZoneOffset.UTC)
        const val Hex = "0123456789ABCDEF"
    }
}

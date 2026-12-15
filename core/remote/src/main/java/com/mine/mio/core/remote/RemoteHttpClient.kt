package com.mine.mio.core.remote

import com.mine.mio.core.server.api.ApiError
import com.mine.mio.core.server.api.ServerInfoResponse
import com.mine.mio.core.server.api.ServerNodeProfile
import com.mine.mio.core.server.api.ServerProtocol
import com.mine.mio.core.server.api.SignedMediaUrlDto
import java.io.IOException
import java.net.URLEncoder
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.job
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.serialization.KSerializer
import kotlinx.serialization.serializer
import okhttp3.Call
import okhttp3.Callback
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

class RemoteApiException(
    val statusCode: Int,
    val code: String,
    override val message: String,
    val retryable: Boolean = false,
) : IOException("HTTP $statusCode [$code]: $message")

sealed interface RemoteFileDownloadResult {
    data object NotFound : RemoteFileDownloadResult
    data object NotModified : RemoteFileDownloadResult
    data class Downloaded(val bytes: Long, val etag: String?) : RemoteFileDownloadResult
}

class RemoteHttpClient(
    val profile: ServerNodeProfile,
    baseClient: OkHttpClient = defaultClient(),
    private val awaitReadyProfile: (suspend () -> ServerNodeProfile)? = null,
) {
    @Volatile
    private var resolvedProfile: ServerNodeProfile? = null

    private val effectiveProfile: ServerNodeProfile get() = resolvedProfile ?: profile
    val baseUrl: String get() = effectiveProfile.normalizedBaseUrl()
    val apiBase: String get() = "$baseUrl${ServerProtocol.API_PREFIX}"

    val httpClient: OkHttpClient = baseClient.newBuilder()
        .connectTimeout(10, TimeUnit.SECONDS)
        .readTimeout(30, TimeUnit.SECONDS)
        .writeTimeout(30, TimeUnit.SECONDS)
        .build()

    // SSE / 长流客户端与进程共享轻量根池（经 newBuilder() 派生，免挂调试拦截器且杜绝每次构造/probe() 泄漏线程池与连接池）。
    val sseClient: OkHttpClient = sharedStreamRootClient.newBuilder()
        .connectTimeout(10, TimeUnit.SECONDS)
        .readTimeout(45, TimeUnit.SECONDS)
        .writeTimeout(15, TimeUnit.SECONDS)
        .pingInterval(20, TimeUnit.SECONDS)
        .retryOnConnectionFailure(true)
        .build()

    // 长传输流客户端（整机备份导出/导入大 zip）：10 分钟读写超时，共享根池且不走抓包拦截器防 OOM。
    val streamClient: OkHttpClient = sharedStreamRootClient.newBuilder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(10, TimeUnit.MINUTES)
        .writeTimeout(10, TimeUnit.MINUTES)
        .build()

    @PublishedApi
    internal val jsonMedia = "application/json; charset=utf-8".toMediaType()

    @PublishedApi
    internal val octetMedia = "application/octet-stream".toMediaType()

    @PublishedApi
    internal suspend fun resolveReadyProfile(): ServerNodeProfile {
        resolvedProfile?.let { return it }
        val gate = awaitReadyProfile ?: return profile
        return gate().also { resolvedProfile = it }
    }

    @PublishedApi
    internal suspend fun awaitRequestBuilder(apiPath: String): Request.Builder =
        newRequestBuilder(apiPath, resolveReadyProfile())

    fun newRequestBuilder(apiPath: String, target: ServerNodeProfile = effectiveProfile): Request.Builder {
        val builder = Request.Builder().url("${target.normalizedBaseUrl()}${ServerProtocol.API_PREFIX}$apiPath")
        if (target.token.isNotBlank()) {
            builder.header("Authorization", "Bearer ${target.token}")
        }
        return builder
    }

    suspend fun probeInfo(): ServerInfoResponse = get("/info")

    suspend fun signedMediaUrl(ref: String): String {
        val ready = resolveReadyProfile()
        val encoded = URLEncoder.encode(ref, "UTF-8")
        val dto: SignedMediaUrlDto = get("/media/sign?ref=$encoded")
        return "${ready.normalizedBaseUrl()}${dto.path}"
    }

    suspend inline fun <reified R> get(path: String): R =
        executeJson(awaitRequestBuilder(path).get().build(), serializer<R>())

    suspend inline fun <reified R> getOrNull(path: String): R? = try {
        get(path)
    } catch (e: RemoteApiException) {
        if (e.statusCode == 404) null else throw e
    }

    suspend inline fun <reified B, reified R> post(path: String, body: B): R {
        val raw = ServerProtocol.json.encodeToString(serializer<B>(), body)
        return executeJson(awaitRequestBuilder(path).post(raw.toRequestBody(jsonMedia)).build(), serializer<R>())
    }

    suspend inline fun <reified R> postEmpty(path: String): R =
        executeJson(awaitRequestBuilder(path).post("".toRequestBody(jsonMedia)).build(), serializer<R>())

    suspend inline fun <reified B, reified R> put(path: String, body: B): R {
        val raw = ServerProtocol.json.encodeToString(serializer<B>(), body)
        return executeJson(awaitRequestBuilder(path).put(raw.toRequestBody(jsonMedia)).build(), serializer<R>())
    }

    suspend inline fun <reified B, reified R> patch(path: String, body: B): R {
        val raw = ServerProtocol.json.encodeToString(serializer<B>(), body)
        return executeJson(awaitRequestBuilder(path).patch(raw.toRequestBody(jsonMedia)).build(), serializer<R>())
    }

    suspend inline fun <reified R> delete(path: String): R =
        executeJson(awaitRequestBuilder(path).delete().build(), serializer<R>())

    suspend fun getBytesOrNull(path: String): ByteArray? = withContext(Dispatchers.IO) {
        val resp = httpClient.newCall(awaitRequestBuilder(path).get().build()).awaitResponse()
        resp.use {
            if (it.code == 404) return@withContext null
            if (!it.isSuccessful || it.code == 202) throw parseError(it)
            it.body.bytes()
        }
    }

    suspend inline fun <reified R> postBytesForJson(
        path: String,
        bytes: ByteArray,
        headers: Map<String, String> = emptyMap(),
    ): R = executeJson(
        awaitRequestBuilder(path).apply {
            headers.forEach { (k, v) -> header(k, v) }
            post(bytes.toRequestBody(octetMedia))
        }.build(),
        serializer<R>(),
        client = streamClient,
    )

    suspend inline fun <reified R> postStreamForJson(
        path: String,
        input: java.io.InputStream,
        headers: Map<String, String> = emptyMap(),
        crossinline onBytesWritten: (Long) -> Unit = {},
    ): R {
        val reqBody = object : okhttp3.RequestBody() {
            override fun contentType() = octetMedia
            override fun writeTo(sink: okio.BufferedSink) {
                val buf = ByteArray(16 * 1024)
                var total = 0L
                while (true) {
                    val read = input.read(buf)
                    if (read <= 0) break
                    sink.write(buf, 0, read)
                    total += read
                    onBytesWritten(total)
                }
            }
        }
        val req = awaitRequestBuilder(path).apply {
            headers.forEach { (k, v) -> header(k, v) }
            post(reqBody)
        }.build()
        return executeJson(req, serializer<R>(), client = streamClient)
    }

    suspend fun postForStream(
        path: String,
        output: java.io.OutputStream,
        headers: Map<String, String> = emptyMap(),
        onBytesRead: (Long, Long) -> Unit = { _, _ -> },
    ): Long = withContext(Dispatchers.IO) {
        val req = awaitRequestBuilder(path).apply {
            headers.forEach { (k, v) -> header(k, v) }
            post(ByteArray(0).toRequestBody(octetMedia))
        }.build()
        val resp = streamClient.newCall(req).awaitResponse()
        resp.use {
            if (!it.isSuccessful || it.code == 202) throw parseError(it)
            val body = it.body
            val contentLength = body.contentLength()
            var total = 0L
            val buf = ByteArray(16 * 1024)
            body.byteStream().use { input ->
                while (true) {
                    val read = input.read(buf)
                    if (read <= 0) break
                    output.write(buf, 0, read)
                    total += read
                    onBytesRead(total, contentLength)
                }
            }
            output.flush()
            total
        }
    }

    suspend inline fun <reified B> postJsonForBytes(path: String, body: B): ByteArray {
        val raw = ServerProtocol.json.encodeToString(serializer<B>(), body)
        return executeBytes(awaitRequestBuilder(path).post(raw.toRequestBody(jsonMedia)).build())
    }

    suspend fun executeBytes(request: Request): ByteArray = withContext(Dispatchers.IO) {
        val resp = streamClient.newCall(request).awaitResponse()
        resp.use {
            if (!it.isSuccessful || it.code == 202) throw parseError(it)
            it.body.bytes()
        }
    }

    suspend fun downloadToFile(
        path: String,
        dest: java.io.File,
        ifNoneMatch: String? = null,
    ): RemoteFileDownloadResult = withContext(Dispatchers.IO) {
        val reqBuilder = awaitRequestBuilder(path).get()
        if (!ifNoneMatch.isNullOrBlank()) {
            reqBuilder.header("If-None-Match", ifNoneMatch)
        }
        val resp = streamClient.newCall(reqBuilder.build()).awaitResponse()
        resp.use {
            when (it.code) {
                304 -> return@withContext RemoteFileDownloadResult.NotModified
                404, 403 -> return@withContext RemoteFileDownloadResult.NotFound
            }
            if (!it.isSuccessful || it.code == 202) throw parseError(it)
            dest.parentFile?.mkdirs()
            val tmp = java.io.File(dest.parentFile, ".tmp_${dest.name}_${System.nanoTime()}")
            var total = 0L
            try {
                tmp.outputStream().use { output ->
                    it.body.byteStream().use { input ->
                        val buf = ByteArray(64 * 1024)
                        while (true) {
                            val read = input.read(buf)
                            if (read <= 0) break
                            output.write(buf, 0, read)
                            total += read
                        }
                    }
                }
                if (dest.exists()) dest.delete()
                if (!tmp.renameTo(dest)) {
                    tmp.copyTo(dest, overwrite = true)
                    tmp.delete()
                }
                RemoteFileDownloadResult.Downloaded(total, it.header("ETag"))
            } catch (t: Throwable) {
                tmp.delete()
                throw t
            }
        }
    }

    inline fun <reified B> postJsonForChunkFlow(path: String, body: B): kotlinx.coroutines.flow.Flow<ByteArray> {
        val raw = ServerProtocol.json.encodeToString(serializer<B>(), body)
        return executeChunkFlow { awaitRequestBuilder(path).post(raw.toRequestBody(jsonMedia)).build() }
    }

    fun executeChunkFlow(request: Request): kotlinx.coroutines.flow.Flow<ByteArray> =
        executeChunkFlow { request }

    @PublishedApi
    internal fun executeChunkFlow(requestProvider: suspend () -> Request): kotlinx.coroutines.flow.Flow<ByteArray> =
        kotlinx.coroutines.flow.flow {
            val call = streamClient.newCall(requestProvider())
            val cancelHook = currentCoroutineContext().job.invokeOnCompletion { if (it != null) call.cancel() }
            try {
                val resp = withContext(Dispatchers.IO) { call.awaitResponse() }
                resp.use {
                    if (!it.isSuccessful || it.code == 202) throw parseError(it)
                    val input = it.body.byteStream()
                    val buf = ByteArray(4096)
                    while (true) {
                        val read = withContext(Dispatchers.IO) { input.read(buf) }
                        if (read <= 0) break
                        emit(buf.copyOf(read))
                    }
                }
            } catch (e: kotlinx.coroutines.CancellationException) {
                call.cancel()
                throw e
            } finally {
                cancelHook.dispose()
            }
        }

    fun openGetStreamBlocking(path: String): java.io.InputStream {
        val req = if (awaitReadyProfile != null && resolvedProfile == null) {
            kotlinx.coroutines.runBlocking { awaitRequestBuilder(path).get().build() }
        } else {
            newRequestBuilder(path).get().build()
        }
        val resp = httpClient.newCall(req).execute()
        if (!resp.isSuccessful) {
            val err = parseError(resp)
            resp.close()
            throw err
        }
        val delegate = resp.body.byteStream()
        return object : java.io.FilterInputStream(delegate) {
            override fun close() {
                try {
                    super.close()
                } finally {
                    resp.close()
                }
            }
        }
    }

    suspend fun <R> executeJson(
        request: Request,
        deserializer: KSerializer<R>,
        client: OkHttpClient = httpClient,
    ): R = withContext(Dispatchers.IO) {
        val resp = client.newCall(request).awaitResponse()
        resp.use {
            val proto = it.header(ServerProtocol.HEADER_PROTOCOL)?.toIntOrNull()
            if (proto != null && proto != ServerProtocol.VERSION) {
                throw RemoteApiException(
                    statusCode = it.code,
                    code = "PROTOCOL_MISMATCH",
                    message = "Server protocol v$proto is incompatible with client v${ServerProtocol.VERSION}",
                )
            }
            if (!it.isSuccessful || it.code == 202) throw parseError(it)
            val text = it.body.string()
            ServerProtocol.json.decodeFromString(deserializer, text)
        }
    }

    private fun parseError(resp: Response): RemoteApiException {
        val text = runCatching { resp.body.string() }.getOrDefault("")
        val parsed = runCatching { ServerProtocol.json.decodeFromString<ApiError>(text) }.getOrNull()
        return RemoteApiException(
            statusCode = resp.code,
            code = parsed?.code ?: "HTTP_${resp.code}",
            message = parsed?.message ?: text.ifBlank { resp.message },
            retryable = parsed?.retryable ?: (resp.code >= 500),
        )
    }

    companion object {
        private val sharedDefaultClient: OkHttpClient by lazy {
            OkHttpClient.Builder()
                .connectTimeout(10, TimeUnit.SECONDS)
                .readTimeout(30, TimeUnit.SECONDS)
                .build()
        }

        private val sharedStreamRootClient: OkHttpClient by lazy {
            OkHttpClient.Builder().build()
        }

        fun defaultClient(): OkHttpClient = sharedDefaultClient

        internal suspend fun Call.awaitResponse(): Response = suspendCancellableCoroutine { cont ->
            cont.invokeOnCancellation { cancel() }
            enqueue(
                object : Callback {
                    override fun onFailure(call: Call, e: IOException) {
                        if (cont.isActive) cont.resumeWithException(e)
                    }

                    override fun onResponse(call: Call, response: Response) {
                        if (cont.isActive) cont.resume(response) else response.close()
                    }
                },
            )
        }
    }
}

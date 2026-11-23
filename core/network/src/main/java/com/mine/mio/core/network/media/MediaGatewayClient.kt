package com.mine.mio.core.network.media

import java.io.FilterOutputStream
import java.io.InputStream
import java.io.OutputStream
import java.util.concurrent.TimeUnit
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.OkHttpClient
import okhttp3.Request

class MediaGatewayClient {
    private val client = OkHttpClient.Builder()
        .followRedirects(false)
        .retryOnConnectionFailure(false)
        .callTimeout(120, TimeUnit.SECONDS)
        .readTimeout(60, TimeUnit.SECONDS)
        .writeTimeout(60, TimeUnit.SECONDS)
        .build()
    private val publicImages by lazy { client.newBuilder().followRedirects(true).followSslRedirects(false).build() }

    fun objectAvailable(url: String): Boolean =
        client.newCall(Request.Builder().url(imageAddress(url)).header("Range", "bytes=0-0").build())
            .execute().use { response ->
                when {
                    response.isSuccessful -> true
                    response.code == 404 -> false
                    else -> throw MediaGatewayError(response.code)
                }
            }

    fun read(url: String, allowHttp: Boolean = false, consume: (InputStream) -> Unit) {
        val address = imageAddress(url, allowHttp)
        val reader = if (allowHttp) publicImages else client
        try {
            reader.newCall(Request.Builder().url(address).build()).execute().use { response ->
                if (!response.isSuccessful) throw MediaGatewayError(response.code)
                check(response.body.contentLength() <= MaxImageBytes) { "媒体体积超限" }
                response.body.byteStream().use { source ->
                    consume(object : java.io.FilterInputStream(source) {
                        private var bytes = 0L
                        private fun limit(count: Int): Int {
                            if (count > 0) bytes += count
                            check(bytes <= MaxImageBytes) { "媒体体积超限" }
                            return count
                        }
                        override fun read(): Int = super.read().also { if (it >= 0) limit(1) }
                        override fun read(buffer: ByteArray, offset: Int, length: Int): Int =
                            limit(super.read(buffer, offset, length))
                    })
                }
            }
        } catch (failure: java.io.IOException) {
            if (failure is MediaGatewayError) throw failure
            throw java.io.IOException("媒体下载连接失败")
        }
    }

    private fun imageAddress(url: String, allowHttp: Boolean = false) =
        requireNotNull(url.toHttpUrlOrNull()?.takeIf {
            (it.isHttps || allowHttp) && it.username.isEmpty() && it.password.isEmpty()
        }) {
            "无效的图片地址"
        }

    companion object {
        const val MaxImageBytes = 20 * 1024 * 1024L
        fun boundedImageOutput(destination: OutputStream): OutputStream = object : FilterOutputStream(destination) {
            private var total = 0L
            private fun count(bytes: Int) {
                total += bytes
                check(total <= MaxImageBytes) { "图片体积超限" }
            }
            override fun write(value: Int) {
                count(1)
                out.write(value)
            }
            override fun write(bytes: ByteArray, offset: Int, length: Int) {
                count(length)
                out.write(bytes, offset, length)
            }
        }
    }
}

class MediaGatewayError(val code: Int) : java.io.IOException("媒体读取失败（HTTP $code）")

package com.mine.mio.core.network.http

import com.mine.mio.core.domain.generation.ImageConfigurationError
import com.mine.mio.core.model.Provider
import com.mine.mio.core.model.ProviderType
import com.mine.mio.core.model.generation.VideoProfile
import com.mine.mio.core.network.imagegen.ImageGenerationRepositoryImpl
import com.mine.mio.core.network.imagegen.advanced.GeneratedImageDownload
import com.mine.mio.core.network.imagegen.advanced.ImageTestServer
import com.mine.mio.core.network.imagegen.advanced.reply
import com.mine.mio.core.network.imagegen.advanced.samplePng
import com.mine.mio.core.network.videogen.VideoNetworkGateway
import kotlinx.coroutines.runBlocking
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import org.junit.jupiter.api.Assertions.assertArrayEquals
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.io.File
import java.net.Inet6Address
import java.net.InetAddress
import java.util.Base64

class OutboundUrlGuardTest {

    @TempDir
    lateinit var tempDir: File

    @Test
    fun `blocks imds loopback private ula and ipv4-mapped ipv6 while preserving tun fake-ip 198_18_0_0_15`() {
        val blockedUrls = listOf(
            "https://169.254.169.254/latest/meta-data/",
            "https://169.254.0.1/link-local",
            "https://127.0.0.1/img.png",
            "https://127.255.255.254:8443/img.png",
            "https://localhost/img.png",
            "https://sub.localhost/img.png",
            "https://printer.local/img.png",
            "https://metadata.google.internal/computeMetadata/v1/",
            "https://metadata.goog/computeMetadata/v1/",
            "https://instance-data/latest/",
            "https://10.0.0.1/internal.png",
            "https://172.16.0.1/internal.png",
            "https://172.31.255.254/internal.png",
            "https://192.168.1.1/router.png",
            "https://100.64.0.1/cgnat.png",
            "https://0.0.0.0/zero.png",
            "https://[::1]/loopback.png",
            "https://[::ffff:127.0.0.1]/mapped.png",
            "https://[::ffff:169.254.169.254]/mapped-imds.png",
            "https://[fe80::1]/link-local.png",
            "https://[fc00::1]/ula.png",
            "https://[fd12:3456:789a::1]/ula.png",
        )
        for (raw in blockedUrls) {
            val err = OutboundUrlGuard.checkUrl(raw.toHttpUrl())
            assertNotNull(err, "expected SSRF block for $raw")
            assertTrue(err!!.contains("SSRF"), "unexpected error for $raw: $err")
        }

        // Explicitly verify raw 16-byte Inet6Address IPv4-mapped forms (not unwrapped by InetAddress.getByName)
        val mappedLoopback = Inet6Address.getByAddress(
            "mapped-loopback",
            byteArrayOf(0, 0, 0, 0, 0, 0, 0, 0, 0, 0, -1, -1, 127, 0, 0, 1),
            null,
        )
        val mappedImds = Inet6Address.getByAddress(
            "mapped-imds",
            byteArrayOf(0, 0, 0, 0, 0, 0, 0, 0, 0, 0, -1, -1, 169.toByte(), 254.toByte(), 169.toByte(), 254.toByte()),
            null,
        )
        assertTrue(OutboundUrlGuard.isPrivateOrLoopbackIp(mappedLoopback))
        assertTrue(OutboundUrlGuard.isAlwaysBlockedIp(mappedImds))
        assertNotNull(
            OutboundUrlGuard.checkUrl(
                "https://rebind.example/img.png".toHttpUrl(),
                resolver = { arrayOf(mappedLoopback) },
            ),
        )

        // Positive: Clash/Mihomo/Surge TUN Fake-IP (198.18.0.0/15) and public IPs MUST be allowed
        for (allowed in listOf("https://198.18.0.1/img.png", "https://198.19.255.254/img.png", "https://93.184.216.34/img.png")) {
            assertNull(OutboundUrlGuard.checkUrl(allowed.toHttpUrl()), "expected $allowed to be allowed")
        }
        assertNull(
            OutboundUrlGuard.checkUrl(
                "https://cdn.example/img.png".toHttpUrl(),
                resolver = { arrayOf(InetAddress.getByName("198.18.0.1")) },
            ),
        )
    }

    @Test
    fun `configured local provider origin exempts only exact same origin and never exempts imds`() {
        val localComfy = "http://127.0.0.1:8188".toHttpUrl()
        assertNull(OutboundUrlGuard.checkUrl("http://127.0.0.1:8188/view?filename=out.png".toHttpUrl(), allowedOrigin = localComfy))
        assertNotNull(OutboundUrlGuard.checkUrl("http://127.0.0.1:8765/api/v1/config".toHttpUrl(), allowedOrigin = localComfy))
        assertNotNull(OutboundUrlGuard.checkUrl("https://169.254.169.254/latest/meta-data/".toHttpUrl(), allowedOrigin = localComfy))

        // Even if someone passes IMDS as allowedOrigin, IMDS/link-local is permanently blocked
        val imdsOrigin = "http://169.254.169.254".toHttpUrl()
        assertNotNull(OutboundUrlGuard.checkUrl("http://169.254.169.254/latest/meta-data/".toHttpUrl(), allowedOrigin = imdsOrigin))
    }

    @Test
    fun `generated image download blocks ssrf direct targets and 302 redirect jumps while allowing same-origin local provider`() = runBlocking {
        val pngBytes = Base64.getDecoder().decode(samplePng)
        val scratch = File(tempDir, "img.tmp")
        val download = GeneratedImageDownload(OkHttpClient())

        // Direct SSRF targets rejected before connect
        for (bad in listOf("https://169.254.169.254/latest/meta-data/", "https://127.0.0.1/a.png", "https://[::ffff:127.0.0.1]/a.png")) {
            val ex = assertThrows(ImageConfigurationError::class.java) {
                runBlocking { download.fetch(bad, scratch) }
            }
            assertTrue(ex.message.orEmpty().contains("SSRF"), "expected SSRF error for $bad, got: ${ex.message}")
        }

        // 302 redirect from an explicitly allowed local server jumping to IMDS or another localhost port must be blocked
        ImageTestServer { req ->
            when (req.requestURI.path) {
                "/to-imds" -> {
                    req.responseHeaders.set("Location", "https://169.254.169.254/latest/meta-data/")
                    req.reply(302, byteArrayOf())
                }
                "/to-other-port" -> {
                    req.responseHeaders.set("Location", "https://127.0.0.1:8765/secret")
                    req.reply(302, byteArrayOf())
                }
                "/local-ok" -> req.reply(200, pngBytes)
                else -> req.reply(404, byteArrayOf())
            }
        }.use { localApi ->
            val origin = localApi.url.toHttpUrl()
            val imdsErr = assertThrows(ImageConfigurationError::class.java) {
                runBlocking { download.fetch("${localApi.url}/to-imds", scratch, allowedOrigin = origin) }
            }
            assertTrue(imdsErr.message.orEmpty().contains("SSRF"))

            val portErr = assertThrows(ImageConfigurationError::class.java) {
                runBlocking { download.fetch("${localApi.url}/to-other-port", scratch, allowedOrigin = origin) }
            }
            assertTrue(portErr.message.orEmpty().contains("SSRF"))

            // Same-origin local provider download succeeds
            download.fetch("${localApi.url}/local-ok", scratch, allowedOrigin = origin)
            assertArrayEquals(pngBytes, scratch.readBytes())
        }
    }

    @Test
    fun `image generation repo and video gateway block ssrf urls and honor configured local origin`() = runBlocking {
        val pngBytes = Base64.getDecoder().decode(samplePng)
        val mp4Bytes = byteArrayOf(0, 0, 0, 24, 102, 116, 121, 112)

        ImageTestServer { req ->
            when (req.requestURI.path) {
                "/v1/images/generations" -> {
                    val target = if (req.requestBody.reader().readText().contains("evil")) {
                        "https://169.254.169.254/latest/meta-data/"
                    } else {
                        "http://127.0.0.1:${req.localAddress.port}/v1/out.png"
                    }
                    req.reply(200, """{"data":[{"url":"$target"}]}""".toByteArray())
                }
                "/v1/out.png" -> req.reply(200, pngBytes)
                "/clip.mp4" -> req.reply(200, mp4Bytes)
                else -> req.reply(404, byteArrayOf())
            }
        }.use { api ->
            val repo = ImageGenerationRepositoryImpl.withClient(OkHttpClient())
            val provider = Provider(id = "local", name = "Local", type = ProviderType.OpenAI, baseUrl = "${api.url}/v1")

            val ssrfErr = assertThrows(IllegalStateException::class.java) {
                runBlocking { repo.generate(provider, "m", "evil") }
            }
            assertTrue(ssrfErr.message.orEmpty().contains("SSRF"), "got: ${ssrfErr.message}")

            // Same-origin local provider image URL succeeds
            assertArrayEquals(pngBytes, repo.generate(provider, "m", "ok"))

            // VideoNetworkGateway blocks SSRF on direct download and cross-port downloadFor, allows same-origin local provider
            val gateway = VideoNetworkGateway(OkHttpClient())
            val outFile = File(tempDir, "video.mp4")
            for (bad in listOf("https://169.254.169.254/v.mp4", "https://127.0.0.1/v.mp4", "https://[::ffff:127.0.0.1]/v.mp4")) {
                val ex = assertThrows(IllegalArgumentException::class.java) {
                    runBlocking { gateway.download(bad, outFile) }
                }
                assertTrue(ex.message.orEmpty().contains("SSRF"), "expected SSRF error for $bad, got: ${ex.message}")
            }
            val localProfile = VideoProfile("p", "local", api.url, "m")
            gateway.downloadFor(localProfile, "k", "${api.url}/clip.mp4", outFile)
            assertArrayEquals(mp4Bytes, outFile.readBytes())
        }
    }
}

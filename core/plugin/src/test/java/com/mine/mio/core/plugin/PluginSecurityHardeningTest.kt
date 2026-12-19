package com.mine.mio.core.plugin

import com.sun.net.httpserver.HttpServer
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.RandomAccessFile
import java.net.InetSocketAddress
import java.nio.file.Files
import java.util.concurrent.atomic.AtomicReference
import java.util.zip.GZIPOutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import kotlin.test.assertFailsWith

class PluginSecurityHardeningTest {

    @TempDir
    lateinit var root: File

    @Test
    fun `PluginManager installFrom rejects symlinks or Windows directory junctions inside staging dir`() = runBlocking {
        val outside = File(root, "outside-secret").apply { mkdirs() }
        File(outside, "credentials.txt").writeText("top-secret-host-data")

        val staging = File(root, "staging/evil-link").apply { mkdirs() }
        File(staging, "manifest.json").writeText(
            """{"id":"evil_link","name":"Evil","version":"1.0.0","tools":[{"name":"ping_evil","description":"ping"}]}""",
        )
        File(staging, "main.js").writeText("function ping_evil() { return 'ok'; }")

        val linkFile = File(staging, "exfil")
        var linkCreated = runCatching {
            Files.createSymbolicLink(linkFile.toPath(), outside.toPath())
            true
        }.getOrDefault(false)
        if (!linkCreated && System.getProperty("os.name").orEmpty().lowercase().contains("win")) {
            val proc = ProcessBuilder("cmd.exe", "/c", "mklink", "/J", linkFile.absolutePath, outside.absolutePath)
                .redirectErrorStream(true)
                .start()
            proc.inputStream.use { it.readBytes() }
            linkCreated = proc.waitFor() == 0 && linkFile.exists()
        }
        assertTrue(linkCreated, "测试环境必须能创建符号链接或 Windows 目录联接点以验证拦截")

        val pluginsDir = File(root, "plugins")
        val manager = PluginManager(pluginsDir, jsEngine = NodeTestJsEngine())
        val ex = assertFailsWith<PluginException> {
            manager.installFrom(staging, existingToolNames = emptySet(), removeSource = false)
        }
        assertTrue(ex.message.orEmpty().contains("符号链接") || ex.message.orEmpty().contains("挂载点"), ex.message)
        assertFalse(File(pluginsDir, "evil_link").exists(), "被拒装插件不得落地")
        assertFalse(File(pluginsDir, "evil_link.installing").exists(), "被拒装插件不得残留 .installing 目录")

        // Remove junction/symlink before JUnit cleans up temp dir
        runCatching { Files.deleteIfExists(linkFile.toPath()) }
        Unit
    }

    @Test
    fun `NodeArchiveExtractor rejects negative tar size without NegativeArraySizeException and enforces zip or tar caps`() {
        // 1. Negative octal size in tar header (extended 'L' entry with size "-1")
        val negTarGz = File(root, "neg-size.tar.gz")
        val negHeader = buildTarHeader(name = "././@LongLink", type = 'L', rawSizeField = "-0000000001")
        GZIPOutputStream(negTarGz.outputStream()).use { gz ->
            gz.write(negHeader)
            gz.write(ByteArray(1024))
        }
        val negEx = assertThrows(PluginSandboxException::class.java) {
            NodeArchiveExtractor.extractTarGz(negTarGz, File(root, "out-neg"))
        }
        assertTrue(negEx.message.orEmpty().contains("大小非法"), negEx.message)

        // 2. Oversized tar.gz archive exceeding maxTotalBytes
        val bigTarGz = File(root, "big.tar.gz")
        val payload = ByteArray(2048) { 'x'.code.toByte() }
        GZIPOutputStream(bigTarGz.outputStream()).use { gz ->
            gz.write(buildTarHeader(name = "node/bin/node", type = '0', rawSizeField = "%011o".format(payload.size)))
            gz.write(payload)
            val pad = (512 - (payload.size % 512)) % 512
            if (pad > 0) gz.write(ByteArray(pad))
            gz.write(ByteArray(1024))
        }
        assertThrows(PluginSandboxException::class.java) {
            NodeArchiveExtractor.extractTarGz(bigTarGz, File(root, "out-big-tar"), maxTotalBytes = 1024L)
        }

        // 3. Oversized zip archive exceeding maxTotalBytes and maxEntries
        val bigZip = File(root, "big.zip")
        ZipOutputStream(bigZip.outputStream()).use { zos ->
            repeat(5) { idx ->
                zos.putNextEntry(ZipEntry("node/file-$idx.txt"))
                zos.write(ByteArray(512) { 'z'.code.toByte() })
                zos.closeEntry()
            }
        }
        assertThrows(PluginSandboxException::class.java) {
            NodeArchiveExtractor.extractZip(bigZip, File(root, "out-big-zip-bytes"), maxTotalBytes = 1024L)
        }
        assertThrows(PluginSandboxException::class.java) {
            NodeArchiveExtractor.extractZip(bigZip, File(root, "out-big-zip-entries"), maxEntries = 3)
        }

        // Positive: valid zip within limits succeeds
        val okDest = File(root, "out-ok-zip")
        NodeArchiveExtractor.extractZip(bigZip, okDest, maxEntries = 10, maxTotalBytes = 10_000L)
        assertTrue(File(okDest, "node/file-0.txt").isFile)
    }

    @Test
    fun `PluginHttp URLConnection fallback strips Authorization, Cookie and Proxy-Authorization on cross-origin redirect`() {
        val targetAuth = AtomicReference<String?>()
        val targetCookie = AtomicReference<String?>()
        val targetProxyAuth = AtomicReference<String?>()
        val targetTrace = AtomicReference<String?>()

        val serverB = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        serverB.createContext("/land") { ex ->
            targetAuth.set(ex.requestHeaders.getFirst("Authorization"))
            targetCookie.set(ex.requestHeaders.getFirst("Cookie"))
            targetProxyAuth.set(ex.requestHeaders.getFirst("Proxy-Authorization"))
            targetTrace.set(ex.requestHeaders.getFirst("X-Trace"))
            val body = "landed".toByteArray()
            ex.sendResponseHeaders(200, body.size.toLong())
            ex.responseBody.use { it.write(body) }
        }
        serverB.start()

        val sameOriginAuth = AtomicReference<String?>()
        val serverA = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        serverA.createContext("/cross") { ex ->
            ex.responseHeaders.add("Location", "http://127.0.0.1:${serverB.address.port}/land")
            ex.sendResponseHeaders(302, -1)
            ex.close()
        }
        serverA.createContext("/same") { ex ->
            ex.responseHeaders.add("Location", "/same-target")
            ex.sendResponseHeaders(302, -1)
            ex.close()
        }
        serverA.createContext("/same-target") { ex ->
            sameOriginAuth.set(ex.requestHeaders.getFirst("Authorization"))
            val body = "same-ok".toByteArray()
            ex.sendResponseHeaders(200, body.size.toLong())
            ex.responseBody.use { it.write(body) }
        }
        serverA.start()

        try {
            val baseA = "http://127.0.0.1:${serverA.address.port}"
            val reqHeaders = mapOf(
                "Authorization" to "Bearer secret-jwt",
                "Cookie" to "sid=super-secret",
                "Proxy-Authorization" to "Basic proxy-secret",
                "X-Trace" to "keep-me",
            )
            // Cross-origin redirect (different port): sensitive headers stripped, X-Trace preserved
            val crossResp = PluginHttp.executeChecked(
                PluginHttpRequest(
                    url = "$baseA/cross",
                    headers = reqHeaders,
                    allowedDomains = setOf("127.0.0.1"),
                ),
                PluginHttp.defaultHttpClient,
            )
            assertEquals(200, crossResp.status)
            assertNull(targetAuth.get(), "跨源重定向必须剥离 Authorization")
            assertNull(targetCookie.get(), "跨源重定向必须剥离 Cookie")
            assertNull(targetProxyAuth.get(), "跨源重定向必须剥离 Proxy-Authorization")
            assertEquals("keep-me", targetTrace.get())

            // Same-origin redirect: Authorization preserved
            val sameResp = PluginHttp.executeChecked(
                PluginHttpRequest(
                    url = "$baseA/same",
                    headers = reqHeaders,
                    allowedDomains = setOf("127.0.0.1"),
                ),
                PluginHttp.defaultHttpClient,
            )
            assertEquals(200, sameResp.status)
            assertEquals("Bearer secret-jwt", sameOriginAuth.get())
        } finally {
            serverA.stop(0)
            serverB.stop(0)
        }
    }

    @Test
    fun `BoundedStderrBuffer caps memory at 64 KiB while draining oversized stream`() {
        val buf = BoundedStderrBuffer(maxBytes = 1024)
        val input = ByteArray(128 * 1024) { 'E'.code.toByte() }
        buf.drainFrom(ByteArrayInputStream(input))
        val snap = buf.snapshot()
        assertTrue(snap.length < 2048, "快照必须有界：len=${snap.length}")
        assertTrue(snap.contains("已截断"), snap)
    }

    @Test
    fun `AgentPluginLoader rejects oversized manifest and ManagedNodeRuntime enforces https + SSRF while preserving 198_18`() {
        val dir = File(root, "huge-manifest").apply { mkdirs() }
        RandomAccessFile(File(dir, "manifest.json"), "rw").use { it.setLength(AgentPluginLoader.MAX_MANIFEST_BYTES + 4096L) }
        File(dir, "main.js").writeText("function x() {}")
        assertThrows(PluginException::class.java) {
            AgentPluginLoader.loadFromDir(dir)
        }

        // ManagedNodeRuntime download URL policy: HTTPS-only + SSRF guard + preserve 198.18.0.0/15
        assertThrows(PluginSandboxException::class.java) {
            ManagedNodeRuntime.validateDownloadUrl("http://nodejs.org/dist/v22.15.0/node.zip")
        }
        assertThrows(PluginSandboxException::class.java) {
            ManagedNodeRuntime.validateDownloadUrl("https://127.0.0.1/node.zip")
        }
        assertThrows(PluginSandboxException::class.java) {
            ManagedNodeRuntime.validateDownloadUrl("https://169.254.169.254/latest/meta-data/")
        }
        val fakeIpUri = ManagedNodeRuntime.validateDownloadUrl("https://198.18.0.1/dist/node.zip")
        assertEquals("https", fakeIpUri.scheme)
    }

    @Test
    fun `PluginNetworkGuard unwraps RFC 6052 well-known NAT64 and 6to4 and blocks entire RFC 8215 64_ff9b_1__48 prefix`() {
        val blocked = listOf(
            "http://[64:ff9b::127.0.0.1]/",
            "http://[64:ff9b::169.254.169.254]/",
            "http://[64:ff9b:1::127.0.0.1]/",
            "http://[64:ff9b:1::169.254.169.254]/",
            "http://[64:ff9b:1:cafe::10.0.0.1]/",
            "http://[64:ff9b:1:1234::1]/",
            "http://[64:ff9b:1:a9fe:00a9:fe00:0808:0808]/",
            "http://[64:ff9b:1::8.8.8.8]/",
            "http://[2002:7f00:0001::1]/",
            "http://[2002:a9fe:a9fe::1]/",
            "http://[2002:c0a8:0101::1]/",
        )
        for (raw in blocked) {
            assertThrows(PluginException::class.java, {
                PluginNetworkGuard.validateTarget(java.net.URI(raw), setOf("http", "https"), allowedDomains = null)
            }, "必须拦截危险 NAT64/6to4 地址：$raw")
        }

        // IMDS embedded in NAT64 / 6to4 and any RFC 8215 64:ff9b:1::/48 local-use NAT64 must stay blocked even with explicit allowedDomains
        for (alwaysBlocked in listOf(
            "64:ff9b::169.254.169.254",
            "64:ff9b:1::169.254.169.254",
            "64:ff9b:1:1234::1",
            "64:ff9b:1:a9fe:00a9:fe00:0808:0808",
            "2002:a9fe:a9fe::1",
        )) {
            val addr = java.net.InetAddress.getByName(alwaysBlocked)
            assertTrue(
                PluginNetworkGuard.isAlwaysBlockedIp(addr),
                "IMDS 嵌入或 RFC 8215 本地 NAT64 地址必须永久拦截：$alwaysBlocked",
            )
            assertThrows(PluginException::class.java) {
                PluginNetworkGuard.validateTarget(
                    java.net.URI("http://[$alwaysBlocked]/latest/meta-data/"),
                    setOf("http"),
                    allowedDomains = setOf(alwaysBlocked),
                )
            }
        }
        assertTrue(
            PluginNetworkGuard.isPrivateOrLoopbackIp(java.net.InetAddress.getByName("64:ff9b:1:1234::1")),
            "RFC 8215 非 /96 本地 NAT64 地址在 isPrivateOrLoopbackIp 中也必须返回 true",
        )

        // Positive: public IPv4 (8.8.8.8) in well-known 64:ff9b::/96 NAT64 / 2002::/16 6to4 and adjacent non-local IPv6 are allowed
        for (pub in listOf("2002:0808:0808::1", "64:ff9b::8.8.8.8", "64:ff9b:2::1", "2606:4700:4700::1111")) {
            val addr = java.net.InetAddress.getByName(pub)
            assertFalse(PluginNetworkGuard.isAlwaysBlockedIp(addr), pub)
            assertFalse(PluginNetworkGuard.isPrivateOrLoopbackIp(addr), pub)
        }
    }

    @Test
    fun `ManagedNodeRuntime downloadFile enforces hard byte cap and deletes partial temp file when exceeded`() = runBlocking {
        assertEquals(256L * 1024 * 1024, ManagedNodeRuntime.MAX_DOWNLOAD_BYTES)
        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        server.createContext("/declared-huge") { ex ->
            val body = ByteArray(4096) { 'A'.code.toByte() }
            ex.sendResponseHeaders(200, body.size.toLong())
            ex.responseBody.use { it.write(body) }
        }
        server.createContext("/chunked-huge") { ex ->
            ex.sendResponseHeaders(200, 0) // chunked, unknown Content-Length
            ex.responseBody.use { out ->
                runCatching {
                    val chunk = ByteArray(512) { 'B'.code.toByte() }
                    repeat(10) { out.write(chunk) }
                }
            }
        }
        server.createContext("/ok") { ex ->
            val body = "portable-node-ok".toByteArray()
            ex.sendResponseHeaders(200, body.size.toLong())
            ex.responseBody.use { it.write(body) }
        }
        server.start()
        try {
            val base = "http://127.0.0.1:${server.address.port}"
            val allowLoopback: (String) -> java.net.URI = { java.net.URI(it) }

            val declaredDest = File(root, "declared-huge.zip")
            assertFailsWith<PluginSandboxException> {
                ManagedNodeRuntime.downloadFile("$base/declared-huge", declaredDest, maxBytes = 1024L, urlValidator = allowLoopback)
            }
            assertFalse(declaredDest.exists(), "超声明体积上限时不得残留文件")

            val chunkedDest = File(root, "chunked-huge.zip")
            assertFailsWith<PluginSandboxException> {
                ManagedNodeRuntime.downloadFile("$base/chunked-huge", chunkedDest, maxBytes = 1024L, urlValidator = allowLoopback)
            }
            assertFalse(chunkedDest.exists(), "流式下载超上限中止后必须删除部分落盘临时文件")

            val okDest = File(root, "ok.zip")
            ManagedNodeRuntime.downloadFile("$base/ok", okDest, maxBytes = 1024L, urlValidator = allowLoopback)
            assertTrue(okDest.isFile)
            assertEquals("portable-node-ok", okDest.readText())
        } finally {
            server.stop(0)
        }
    }

    @Test
    fun `validatePluginId, uninstall, PluginStorage, and installFrom block path traversal, dot data deletion, UNC, and external removeSource`() = runBlocking {
        val pluginsDir = File(root, "plugins-sec").apply { mkdirs() }
        val dataMarker = File(pluginsDir, ".data/keep_plugin/config.json").apply {
            parentFile?.mkdirs()
            writeText("""{"token":"keep-me"}""")
        }
        val parentMarker = File(root, "precious-sibling.txt").apply { writeText("DO_NOT_DELETE") }
        val manager = PluginManager(pluginsDir, jsEngine = NodeTestJsEngine())

        val badIds = listOf(
            "",
            "   ",
            ".",
            "..",
            ".data",
            ".DATA",
            ".staging",
            ".hidden",
            "state.json",
            "STATE.JSON",
            "enabled.json",
            "ui_enabled.json",
            "demo.installing",
            "CON",
            "NUL",
            "COM1",
            "LPT9",
            "CON.txt",
            "trailing.",
            " leading",
            "trailing ",
            "a..b",
            "a/b",
            """a\b""",
            "a:b",
            "a\u0000b",
            "a\u0007b",
            "bad!id",
            "a".repeat(129),
        )
        for (badId in badIds) {
            assertFailsWith<PluginException>("validatePluginId must reject '$badId'") {
                validatePluginId(badId)
            }
            assertFailsWith<PluginException>("PluginStorage.pluginDir must reject '$badId'") {
                manager.storage.pluginDir(badId)
            }
            assertFailsWith<PluginException>("uninstall must reject '$badId'") {
                manager.uninstall(badId)
            }
            assertFailsWith<PluginException>("setEnabled must reject '$badId'") {
                manager.setEnabled(badId, false)
            }
            assertFailsWith<PluginException>("setUiEnabled must reject '$badId'") {
                manager.setUiEnabled(badId, false)
            }
        }
        assertTrue(dataMarker.isFile, "uninstall('.data') must never delete pluginsDir/.data")
        assertTrue(parentMarker.isFile, "uninstall('..') must never delete parent directory files")

        // Negative: installFrom(externalDir, removeSource=true) must be rejected WITHOUT deleting externalDir
        val externalDir = File(root, "victim-project").apply { mkdirs() }
        File(externalDir, "manifest.json").writeText(
            """{"id":"ext_demo","name":"Ext","version":"1.0.0","tools":[{"name":"ext_ping","description":"ping"}]}""",
        )
        File(externalDir, "main.js").writeText("function ext_ping() { return 'ok'; }")
        val victimData = File(externalDir, "important.txt").apply { writeText("MUST_SURVIVE") }

        assertFailsWith<PluginException>("external dir with removeSource=true must be rejected") {
            manager.installFrom(externalDir, existingToolNames = emptySet(), removeSource = true)
        }
        assertTrue(externalDir.isDirectory && victimData.isFile, "External dir must survive rejected installFrom(removeSource=true)")
        assertFalse(File(pluginsDir, "ext_demo").exists(), "Rejected install must not land plugin")

        // Negative: UNC / mixed-slash / device / ADS paths rejected before touching disk
        for (badSource in listOf(
            """\\attacker\share\plugin""",
            "//attacker/share/plugin",
            """\/attacker\share\plugin""",
            """/\attacker\share\plugin""",
            "${externalDir.absolutePath}:ads",
        )) {
            assertFailsWith<PluginException>("installFrom must reject unsafe path $badSource") {
                manager.installFrom(File(badSource), existingToolNames = emptySet(), removeSource = false)
            }
        }

        // Positive: valid staged zip installed with removeSource=true succeeds and cleans only staged dir
        val zipOut = ByteArrayOutputStream()
        ZipOutputStream(zipOut).use { zos ->
            zos.putNextEntry(ZipEntry("manifest.json"))
            zos.write("""{"id":"safe_zip","name":"SafeZip","version":"1.0.0","tools":[{"name":"safe_ping","description":"ping"}]}""".toByteArray())
            zos.closeEntry()
            zos.putNextEntry(ZipEntry("main.js"))
            zos.write("function safe_ping() { return 'ok'; }".toByteArray())
            zos.closeEntry()
        }
        val staged = manager.stageFromZip(zipOut.toByteArray())
        val installed = manager.installFrom(staged.stagingDir, existingToolNames = emptySet(), removeSource = true)
        assertEquals("safe_zip", installed.id)
        assertFalse(staged.stagingDir.exists(), "Controlled staging dir should be removed after removeSource=true")
        assertTrue(File(pluginsDir, "safe_zip").isDirectory)
        assertEquals("safe_zip", validatePluginId("safe_zip"))

        // Negative: uninstall("state.json") must be rejected and preserve disabled state in state.json;
        // uninstall must also never delete regular files directly under pluginsDir
        manager.setEnabled("safe_zip", false)
        val stateFile = File(pluginsDir, PluginManager.STATE_FILE)
        assertTrue(stateFile.isFile)
        assertFailsWith<PluginException> { manager.uninstall("state.json") }
        assertTrue(stateFile.isFile, "state.json must survive rejected uninstall")
        assertFalse(manager.plugins.value.first { it.manifest.id == "safe_zip" }.enabled, "disabled plugin must stay disabled")
        val strayFile = File(pluginsDir, "stray_note.txt").apply { writeText("KEEP_FILE") }
        manager.uninstall("stray_note.txt")
        assertTrue(strayFile.isFile, "uninstall must never delete regular files directly under pluginsDir")
    }

    private fun buildTarHeader(name: String, type: Char, rawSizeField: String): ByteArray {
        val header = ByteArray(512)
        name.toByteArray(Charsets.UTF_8).copyInto(header, 0)
        "0000644\u0000".toByteArray(Charsets.US_ASCII).copyInto(header, 100)
        "0000000\u0000".toByteArray(Charsets.US_ASCII).copyInto(header, 108)
        "0000000\u0000".toByteArray(Charsets.US_ASCII).copyInto(header, 116)
        (rawSizeField + "\u0000").toByteArray(Charsets.US_ASCII).copyInto(header, 124)
        "00000000000\u0000".toByteArray(Charsets.US_ASCII).copyInto(header, 136)
        for (i in 148..155) header[i] = ' '.code.toByte()
        header[156] = type.code.toByte()
        "ustar\u000000".toByteArray(Charsets.US_ASCII).copyInto(header, 257)
        val sum = header.sumOf { it.toInt() and 0xFF }
        "%06o\u0000 ".format(sum).toByteArray(Charsets.US_ASCII).copyInto(header, 148)
        return header
    }
}

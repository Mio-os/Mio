package com.mine.minechat.core.network.imagegen.advanced

import com.sun.net.httpserver.*
import java.io.File
import java.net.InetSocketAddress
import java.nio.file.Files
import java.security.KeyStore
import javax.net.ssl.*

internal const val samplePng = "iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAIAAACQd1PeAAAADElEQVR4nGP4z8AAAAMBAQDJ/pLvAAAAAElFTkSuQmCC"

internal fun HttpExchange.reply(code: Int, bytes: ByteArray) = use {
    sendResponseHeaders(code, bytes.size.toLong()); responseBody.write(bytes)
}

internal class ImageTestServer(secure: Boolean = false, handler: (HttpExchange) -> Unit) : AutoCloseable {
    private val address = InetSocketAddress("127.0.0.1", 0)
    private val server: HttpServer = if (secure) HttpsServer.create(address, 0).also {
        it.httpsConfigurator = HttpsConfigurator(tls.first)
    } else HttpServer.create(address, 0)
    val url = "${if (secure) "https" else "http"}://127.0.0.1:${server.address.port}"
    init { server.createContext("/", handler); server.start() }
    override fun close() = server.stop(0)

    companion object {
        val tls by lazy {
            val tmp = Files.createTempDirectory("image-contract-tls").toFile()
            val store = tmp.resolve("test.p12")
            val password = "fixture-only"
            try {
                val keytool = File(System.getProperty("java.home"), "bin/keytool").path
                val process = ProcessBuilder(keytool, "-genkeypair", "-alias", "cdn", "-keyalg", "EC", "-dname", "CN=localhost",
                    "-ext", "SAN=ip:127.0.0.1", "-keystore", store.path, "-storetype", "PKCS12", "-storepass", password).redirectErrorStream(true).start()
                val log = process.inputStream.bufferedReader().readText(); check(process.waitFor() == 0) { log }
                val keys = KeyStore.getInstance("PKCS12").apply { store.inputStream().use { load(it, password.toCharArray()) } }
                val km = KeyManagerFactory.getInstance(KeyManagerFactory.getDefaultAlgorithm()).apply { init(keys, password.toCharArray()) }
                val tm = TrustManagerFactory.getInstance(TrustManagerFactory.getDefaultAlgorithm()).apply { init(keys) }
                SSLContext.getInstance("TLS").apply { init(km.keyManagers, tm.trustManagers, null) } to tm.trustManagers.filterIsInstance<X509TrustManager>().single()
            } finally { store.delete(); tmp.delete() }
        }
    }
}

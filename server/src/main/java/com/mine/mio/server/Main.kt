package com.mine.mio.server

import com.mine.mio.core.assembly.detectLanIpv4Addresses
import com.mine.mio.core.server.ServerConfig
import java.io.File
import java.util.concurrent.CountDownLatch
import kotlinx.coroutines.runBlocking

fun main(args: Array<String>) {
    configureDefaultSlf4jProperties()
    HeadlessMioServer.installConsoleLogging()
    val options = try {
        ServerCli.parse(args)
    } catch (e: HelpRequestedException) {
        println(e.message)
        return
    } catch (e: IllegalArgumentException) {
        System.err.println(e.message)
        kotlin.system.exitProcess(2)
    }

    val server = runBlocking { HeadlessMioServer.start(options) }
    val port = runBlocking { server.actualPort() }
    val latch = CountDownLatch(1)

    Runtime.getRuntime().addShutdownHook(
        Thread({
            server.close()
            latch.countDown()
        }, "mio-server-shutdown"),
    )

    println("Mio server listening on http://${options.host}:$port")
    println("Local loopback: http://127.0.0.1:$port")
    if (!ServerConfig.isLoopbackHost(options.host)) {
        detectLanIpv4Addresses().forEach { ip ->
            println("LAN endpoint: http://$ip:$port")
        }
    }
    println("Platform: ${options.platform.displayName} (${System.getProperty("os.arch").orEmpty()}) · mode=${options.platform.defaultRuntimeMode.wire}")
    println("Node: ${server.identity.state.name} (${server.identity.state.nodeId})")
    println("Data directory: ${options.dataDir.absolutePath}")
    if (server.identity.generatedNow) {
        println("Generated Bearer token saved in: ${server.identity.stateFile.absolutePath}")
    }
    latch.await()
}

private fun configureDefaultSlf4jProperties() {
    val defaults = mapOf(
        "org.slf4j.simpleLogger.showDateTime" to "true",
        "org.slf4j.simpleLogger.dateTimeFormat" to "yyyy-MM-dd HH:mm:ss.SSS",
        "org.slf4j.simpleLogger.showThreadName" to "false",
        "org.slf4j.simpleLogger.defaultLogLevel" to "info",
    )
    defaults.forEach { (k, v) ->
        if (System.getProperty(k) == null) System.setProperty(k, v)
    }
}

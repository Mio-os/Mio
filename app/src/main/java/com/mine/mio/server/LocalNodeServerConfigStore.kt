package com.mine.mio.server

import android.content.Context
import android.os.Build
import com.mine.mio.core.domain.remote.LocalNodeServerState
import com.mine.mio.core.model.HostPlatform
import com.mine.mio.core.model.NodeRuntimeMode
import com.mine.mio.core.repository.security.ApiKeyCipher
import com.mine.mio.core.server.api.LOCAL_NODE_ID
import com.mine.mio.core.server.api.ServerNodeProfile
import com.mine.mio.core.server.api.ServerProtocol
import java.io.File
import java.io.FileOutputStream
import java.net.Inet4Address
import java.net.NetworkInterface
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.security.SecureRandom
import java.util.Base64
import java.util.UUID
import kotlinx.serialization.Serializable

@Serializable
internal data class StoredLocalServerConfig(
    val mode: String = HostPlatform.ANDROID.defaultRuntimeMode.wire,
    val port: Int = LocalNodeServerState.DEFAULT_LOCAL_SERVER_PORT,
    val exposeLan: Boolean = false,
    val nodeId: String = "",
    val nodeName: String = "",
    val encryptedToken: String = "",
    val useRustEngine: Boolean = true,
)

@Serializable
internal data class LocalServerRuntimeStatus(
    val running: Boolean = false,
    val pid: Int? = null,
    val boundHost: String = "127.0.0.1",
    val actualPort: Int = LocalNodeServerState.DEFAULT_LOCAL_SERVER_PORT,
    val updatedAtMs: Long = 0L,
    val error: String? = null,
)

internal data class ResolvedLocalServerConfig(
    val mode: NodeRuntimeMode,
    val port: Int,
    val exposeLan: Boolean,
    val nodeId: String,
    val nodeName: String,
    val token: String,
    val useRustEngine: Boolean = true,
) {
    val bindHost: String get() = if (exposeLan) "0.0.0.0" else "127.0.0.1"
    val loopbackUrl: String get() = "http://127.0.0.1:$port"

    fun toLoopbackProfile(): ServerNodeProfile = ServerNodeProfile(
        id = LOCAL_NODE_ID,
        name = "本机 Server",
        baseUrl = loopbackUrl,
        token = token,
        lastNodeId = nodeId,
        lastOsName = "Android ${Build.VERSION.RELEASE}",
    )
}

/**
 * Android 本机内核与局域网服务配置存储：
 * 配置文件落在 `noBackupFilesDir/local_node_server.json`，访问令牌经 Android Keystore 加密，
 * 通过原子替换安全落盘。
 */
internal class LocalNodeServerConfigStore(
    private val configFile: File,
    private val statusFile: File,
    private val cipher: ApiKeyCipher,
    private val defaultNodeName: () -> String = {
        val model = runCatching { "${Build.MANUFACTURER} ${Build.MODEL}".trim() }.getOrDefault("")
        model.ifBlank { "Android Mio" }
    },
) {
    @Synchronized
    fun readOrInit(): ResolvedLocalServerConfig {
        val raw = readStoredConfig()
        val mode = NodeRuntimeMode.parse(raw?.mode) ?: HostPlatform.ANDROID.defaultRuntimeMode
        val port = (raw?.port ?: LocalNodeServerState.DEFAULT_LOCAL_SERVER_PORT)
            .takeIf { it in 1024..65535 } ?: LocalNodeServerState.DEFAULT_LOCAL_SERVER_PORT
        val exposeLan = raw?.exposeLan ?: false
        val nodeId = raw?.nodeId?.takeIf { it.isNotBlank() } ?: UUID.randomUUID().toString()
        val nodeName = raw?.nodeName?.takeIf { it.isNotBlank() } ?: defaultNodeName()
        val existingToken = raw?.encryptedToken
            ?.takeIf { it.isNotBlank() }
            ?.let { enc -> runCatching { cipher.decrypt(enc) }.getOrNull() }
            ?.takeIf { it.isNotBlank() }
        val token = existingToken ?: generateSecureToken()
        val resolved = ResolvedLocalServerConfig(
            mode = mode,
            port = port,
            exposeLan = exposeLan,
            nodeId = nodeId,
            nodeName = nodeName,
            token = token,
            useRustEngine = raw?.useRustEngine ?: true,
        )
        if (raw == null || raw.nodeId.isBlank() || raw.nodeName.isBlank() || existingToken == null) {
            writeConfig(resolved)
        }
        return resolved
    }

    @Synchronized
    fun updateMode(mode: NodeRuntimeMode): ResolvedLocalServerConfig {
        val next = readOrInit().copy(mode = mode)
        writeConfig(next)
        return next
    }

    @Synchronized
    fun updateUseRustEngine(enabled: Boolean): ResolvedLocalServerConfig {
        val next = readOrInit().copy(useRustEngine = enabled)
        writeConfig(next)
        return next
    }

    @Synchronized
    fun updateNetwork(port: Int, exposeLan: Boolean): ResolvedLocalServerConfig {
        require(port in 1024..65535) { "端口范围需在 1024～65535 之间" }
        val next = readOrInit().copy(port = port, exposeLan = exposeLan)
        writeConfig(next)
        return next
    }

    @Synchronized
    fun rotateToken(): ResolvedLocalServerConfig {
        val next = readOrInit().copy(token = generateSecureToken())
        writeConfig(next)
        return next
    }

    fun readRuntimeStatus(): LocalServerRuntimeStatus? {
        if (!statusFile.isFile) return null
        return runCatching {
            ServerProtocol.json.decodeFromString<LocalServerRuntimeStatus>(statusFile.readText())
        }.getOrNull()
    }

    fun writeRuntimeStatus(status: LocalServerRuntimeStatus) {
        writeAtomic(statusFile, ServerProtocol.json.encodeToString(status))
    }

    private fun readStoredConfig(): StoredLocalServerConfig? {
        if (!configFile.isFile) return null
        return runCatching {
            ServerProtocol.json.decodeFromString<StoredLocalServerConfig>(configFile.readText())
        }.getOrNull()
    }

    private fun writeConfig(config: ResolvedLocalServerConfig) {
        val stored = StoredLocalServerConfig(
            mode = config.mode.wire,
            port = config.port,
            exposeLan = config.exposeLan,
            nodeId = config.nodeId,
            nodeName = config.nodeName,
            encryptedToken = cipher.encrypt(config.token),
            useRustEngine = config.useRustEngine,
        )
        writeAtomic(configFile, ServerProtocol.json.encodeToString(stored))
    }

    companion object {
        private const val CONFIG_FILE_NAME = "local_node_server.json"
        private const val STATUS_FILE_NAME = "local_node_server_runtime.json"

        fun configFile(context: Context): File = File(context.noBackupFilesDir, CONFIG_FILE_NAME)

        fun statusFile(context: Context): File = File(context.noBackupFilesDir, STATUS_FILE_NAME)

        /**
         * 启动最早期免 Koin / 免 Keystore 快速读取运行模式（Android 默认 `EMBEDDED`）。
         */
        fun readModeFast(context: Context): NodeRuntimeMode {
            val file = configFile(context)
            if (!file.isFile) return HostPlatform.ANDROID.defaultRuntimeMode
            val stored = runCatching {
                ServerProtocol.json.decodeFromString<StoredLocalServerConfig>(file.readText())
            }.getOrNull()
            return NodeRuntimeMode.parse(stored?.mode) ?: HostPlatform.ANDROID.defaultRuntimeMode
        }

        /**
         * 启动最早期免 Koin / 免 Keystore 快速读取内核引擎选择（Android 默认 `true` = 主进程 Rust；
         * 无原生 `.so` 或用户手动切回 JVM 时返回 `false`）。
         */
        fun readUseRustEngineFast(context: Context): Boolean {
            val file = configFile(context)
            if (!file.isFile) return true
            val stored = runCatching {
                ServerProtocol.json.decodeFromString<StoredLocalServerConfig>(file.readText())
            }.getOrNull()
            return stored?.useRustEngine ?: true
        }

        /** 快速读取是否启用主进程 Rust 局域网开放（供开机自启与保活服务免 Koin 判定）。 */
        fun readExposeLanFast(context: Context): Boolean {
            if (!isEmbeddedRustFast(context)) return false
            val file = configFile(context)
            if (!file.isFile) return false
            val stored = runCatching {
                ServerProtocol.json.decodeFromString<StoredLocalServerConfig>(file.readText())
            }.getOrNull()
            return stored?.exposeLan == true
        }

        /**
         * 当前主进程是否运行「单进程 JVM 内核」——后台广播与 Job 唯一守卫，
         * 处于主进程 Rust 核时严禁触碰 JVM `AgentRuntime` / Room 5 库。
         */
        fun isJvmLocalKernelFast(context: Context): Boolean {
            val useRust = readUseRustEngineFast(context) &&
                com.mine.mio.platform.rustcore.MioRustNative.isAvailable()
            return !useRust
        }

        /** 当前主进程是否运行「单进程直嵌 Rust 内核」。 */
        fun isEmbeddedRustFast(context: Context): Boolean =
            readUseRustEngineFast(context) &&
                com.mine.mio.platform.rustcore.MioRustNative.isAvailable()

        fun generateSecureToken(): String {
            val bytes = ByteArray(32)
            SecureRandom().nextBytes(bytes)
            return Base64.getUrlEncoder().withoutPadding().encodeToString(bytes)
        }

        fun detectLanIpv4Addresses(): List<String> = runCatching {
            val result = linkedSetOf<String>()
            val ifaces = NetworkInterface.getNetworkInterfaces() ?: return emptyList()
            while (ifaces.hasMoreElements()) {
                val iface = ifaces.nextElement()
                if (!iface.isUp || iface.isLoopback || iface.isVirtual) continue
                val addrs = iface.inetAddresses
                while (addrs.hasMoreElements()) {
                    val addr = addrs.nextElement()
                    if (addr is Inet4Address && !addr.isLoopbackAddress && !addr.isLinkLocalAddress) {
                        addr.hostAddress?.takeIf { it.isNotBlank() }?.let(result::add)
                    }
                }
            }
            result.toList().sorted()
        }.getOrDefault(emptyList())

        private fun writeAtomic(target: File, content: String) {
            target.parentFile?.mkdirs()
            val tmp = File(target.parentFile, "${target.name}.${Process.myPid()}.tmp")
            FileOutputStream(tmp).use { fos ->
                fos.write(content.toByteArray(Charsets.UTF_8))
                fos.fd.sync()
            }
            try {
                Files.move(tmp.toPath(), target.toPath(), StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
            } catch (_: Throwable) {
                Files.move(tmp.toPath(), target.toPath(), StandardCopyOption.REPLACE_EXISTING)
            }
        }
    }
}

private object Process {
    fun myPid(): Int = runCatching { android.os.Process.myPid() }.getOrDefault(0)
}

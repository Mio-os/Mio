package com.mine.mio.server

import com.mine.mio.core.model.HostPlatform
import com.mine.mio.core.server.api.ServerProtocol
import java.io.File
import java.net.InetAddress
import java.nio.file.Files
import java.nio.file.attribute.PosixFilePermissions
import java.security.SecureRandom
import java.util.Base64
import java.util.UUID
import kotlinx.serialization.Serializable

data class ServerLaunchOptions(
    val dataDir: File,
    val host: String = "127.0.0.1",
    val port: Int = 8765,
    val explicitToken: String? = null,
    val explicitName: String? = null,
    val directAccess: Boolean = false,
    val workspaceDir: File? = null,
    val platform: HostPlatform = HostPlatform.detectJvm(),
    val nodeBinary: String? = null,
    val browserBinary: String? = null,
    val autoProvisionRuntime: Boolean = true,
)

@Serializable
data class PersistedServerState(
    val nodeId: String,
    val token: String,
    val name: String,
)

data class ResolvedServerIdentity(
    val state: PersistedServerState,
    val stateFile: File,
    val generatedNow: Boolean,
)

object ServerCli {
    fun parse(args: Array<String>, env: Map<String, String> = System.getenv()): ServerLaunchOptions {
        var dataDir = File(env["MIO_DATA_DIR"]?.takeIf { it.isNotBlank() } ?: defaultDataDir().absolutePath)
        var host = env["MIO_HOST"]?.takeIf { it.isNotBlank() } ?: "127.0.0.1"
        var port = env["MIO_PORT"]?.trim()?.toIntOrNull() ?: 8765
        var token: String? = env["MIO_SERVER_TOKEN"]?.takeIf { it.isNotBlank() }
        var name: String? = env["MIO_NODE_NAME"]?.takeIf { it.isNotBlank() }
        var directAccess = false
        var workspaceDir: File? = env["MIO_WORKSPACE_DIR"]?.takeIf { it.isNotBlank() }?.let(::File)
        var platform = HostPlatform.parse(env["MIO_PLATFORM"]) ?: HostPlatform.detectJvm()
        var nodeBinary: String? = env["MIO_NODE_BIN"]?.takeIf { it.isNotBlank() }
        var browserBinary: String? = env["MIO_BROWSER_BIN"]?.takeIf { it.isNotBlank() }
        var autoProvisionRuntime = env["MIO_AUTO_RUNTIME"]?.trim()?.lowercase() !in setOf("0", "false", "no", "off")

        var i = 0
        while (i < args.size) {
            when (val arg = args[i]) {
                "--data-dir" -> {
                    dataDir = File(requireValue(args, ++i, arg))
                }
                "--host" -> {
                    host = requireValue(args, ++i, arg)
                }
                "--expose-lan" -> {
                    host = "0.0.0.0"
                }
                "--port" -> {
                    port = requireValue(args, ++i, arg).toIntOrNull()
                        ?: throw IllegalArgumentException("Invalid --port value: ${args[i]}")
                }
                "--token" -> {
                    token = requireValue(args, ++i, arg)
                }
                "--name" -> {
                    name = requireValue(args, ++i, arg)
                }
                "--direct-access" -> {
                    directAccess = true
                }
                "--workspace-dir" -> {
                    workspaceDir = File(requireValue(args, ++i, arg))
                }
                "--platform" -> {
                    val raw = requireValue(args, ++i, arg)
                    val parsed = HostPlatform.parse(raw)?.takeIf { it.isDesktopOrServer }
                        ?: throw IllegalArgumentException("Invalid --platform value: $raw (expected linux or windows)")
                    platform = parsed
                }
                "--node-bin" -> {
                    nodeBinary = requireValue(args, ++i, arg)
                }
                "--browser-bin" -> {
                    browserBinary = requireValue(args, ++i, arg)
                }
                "--no-auto-runtime" -> {
                    autoProvisionRuntime = false
                }
                "--help", "-h" -> {
                    throw HelpRequestedException(USAGE)
                }
                else -> throw IllegalArgumentException("Unknown argument: $arg\n$USAGE")
            }
            i++
        }
        return ServerLaunchOptions(
            dataDir = dataDir.absoluteFile,
            host = host,
            port = port,
            explicitToken = token,
            explicitName = name,
            directAccess = directAccess,
            workspaceDir = workspaceDir?.absoluteFile,
            platform = platform,
            nodeBinary = nodeBinary,
            browserBinary = browserBinary,
            autoProvisionRuntime = autoProvisionRuntime,
        )
    }

    fun resolveIdentity(options: ServerLaunchOptions): ResolvedServerIdentity {
        options.dataDir.mkdirs()
        val stateFile = File(options.dataDir, "server.json")
        val existing = runCatching {
            if (stateFile.isFile) ServerProtocol.json.decodeFromString<PersistedServerState>(stateFile.readText()) else null
        }.getOrNull()

        val generatedToken = existing == null && options.explicitToken == null
        val resolved = PersistedServerState(
            nodeId = existing?.nodeId?.takeIf { it.isNotBlank() } ?: UUID.randomUUID().toString(),
            token = options.explicitToken ?: existing?.token?.takeIf { it.isNotBlank() } ?: generateToken(),
            name = options.explicitName?.takeIf { it.isNotBlank() }
                ?: existing?.name?.takeIf { it.isNotBlank() }
                ?: defaultNodeName(),
        )

        if (existing != resolved || !stateFile.isFile) {
            stateFile.writeText(ServerProtocol.json.encodeToString(resolved))
            restrictOwnerOnly(stateFile)
        }
        return ResolvedServerIdentity(resolved, stateFile, generatedNow = generatedToken)
    }

    private fun requireValue(args: Array<String>, index: Int, flag: String): String {
        if (index >= args.size) throw IllegalArgumentException("Missing value for $flag")
        return args[index]
    }

    private fun generateToken(): String {
        val bytes = ByteArray(32)
        SecureRandom().nextBytes(bytes)
        return Base64.getUrlEncoder().withoutPadding().encodeToString(bytes)
    }

    private fun defaultDataDir(): File = File(System.getProperty("user.home"), ".mio-server")

    private fun defaultNodeName(): String = runCatching {
        InetAddress.getLocalHost().hostName?.takeIf { it.isNotBlank() }
    }.getOrNull() ?: "Mio Server"

    private fun restrictOwnerOnly(file: File) {
        runCatching {
            Files.setPosixFilePermissions(file.toPath(), PosixFilePermissions.fromString("rw-------"))
        }
    }

    const val USAGE = """Usage: mio-server [options]
  --data-dir <path>      Data directory (default: ~/.mio-server or MIO_DATA_DIR)
  --host <host>          Bind address (default: 127.0.0.1 or MIO_HOST)
  --expose-lan           Bind 0.0.0.0 to accept LAN/WAN peer connections (requires Bearer token)
  --port <port>          Bind port (default: 8765 or MIO_PORT)
  --token <token>        Bearer token (default: MIO_SERVER_TOKEN or auto-generated in server.json)
  --name <name>          Display name for this server node (or MIO_NODE_NAME)
  --platform <os>        Override host platform dispatch (linux | windows)
  --node-bin <path>      Explicit Node.js 22.13+ executable path (or MIO_NODE_BIN)
  --browser-bin <path>   Explicit Chrome/Edge/Chromium executable path (or MIO_BROWSER_BIN)
  --no-auto-runtime      Disable automatic download of managed Node.js, rg, and headless Chromium runtimes
  --direct-access        Enable host workspace direct access
  --workspace-dir <path> Default user working directory (or MIO_WORKSPACE_DIR)"""
}

class HelpRequestedException(message: String) : RuntimeException(message)

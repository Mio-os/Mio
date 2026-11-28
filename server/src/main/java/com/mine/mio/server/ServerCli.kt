package com.mine.mio.server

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
        var host = "127.0.0.1"
        var port = 8765
        var token: String? = env["MIO_SERVER_TOKEN"]?.takeIf { it.isNotBlank() }
        var name: String? = null
        var directAccess = false

        var i = 0
        while (i < args.size) {
            when (val arg = args[i]) {
                "--data-dir" -> {
                    dataDir = File(requireValue(args, ++i, arg))
                }
                "--host" -> {
                    host = requireValue(args, ++i, arg)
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
  --data-dir <path>   Data directory (default: ~/.mio-server or MIO_DATA_DIR)
  --host <host>       Bind address (default: 127.0.0.1)
  --port <port>       Bind port (default: 8765)
  --token <token>     Bearer token (default: MIO_SERVER_TOKEN or auto-generated in server.json)
  --name <name>       Display name for this server node
  --direct-access     Enable host workspace direct access"""
}

class HelpRequestedException(message: String) : RuntimeException(message)

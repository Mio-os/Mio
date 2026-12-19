package com.mine.mio.core.device.windows

import java.nio.charset.StandardCharsets
import java.util.Base64
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runInterruptible
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject

data class PowerShellExecResult(
    val exitCode: Int,
    val stdout: String,
    val stderr: String,
)

fun interface WindowsScriptRunner {
    suspend fun run(script: String, payload: JsonObject, timeoutMs: Long): PowerShellExecResult
}

/**
 * Windows PowerShell（.NET Framework）安全执行桥：
 * - 脚本以 UTF-16LE Base64 经 `-EncodedCommand` 投递；
 * - 调用参数以 UTF-8 Base64 JSON 经环境变量 `MIO_DEV_PAYLOAD` 传入，彻底杜绝命令行拼接注入与中文乱码；
 * - 统一开启 UTF-8 标准输出，支持协程取消与超时强杀进程树。
 */
class ProcessWindowsScriptRunner(
    private val shellExecutable: String = "powershell.exe",
) : WindowsScriptRunner {

    override suspend fun run(script: String, payload: JsonObject, timeoutMs: Long): PowerShellExecResult =
        withContext(Dispatchers.IO) {
            val wrapped = buildString {
                append("\$ProgressPreference = 'SilentlyContinue';\n")
                append("[Console]::InputEncoding = [System.Text.Encoding]::UTF8;\n")
                append("[Console]::OutputEncoding = [System.Text.Encoding]::UTF8;\n")
                append("\$OutputEncoding = [System.Text.Encoding]::UTF8;\n")
                append("\$ErrorActionPreference = 'Stop';\n")
                append("\$rawB64 = [Environment]::GetEnvironmentVariable('MIO_DEV_PAYLOAD');\n")
                append("\$payloadJson = if ([string]::IsNullOrEmpty(\$rawB64)) { '{}' } else { [System.Text.Encoding]::UTF8.GetString([Convert]::FromBase64String(\$rawB64)) };\n")
                append("\$P = \$payloadJson | ConvertFrom-Json;\n")
                append(script)
            }
            val encodedScript = Base64.getEncoder()
                .encodeToString(wrapped.toByteArray(StandardCharsets.UTF_16LE))
            val payloadB64 = Base64.getEncoder()
                .encodeToString(Json.encodeToString(JsonObject.serializer(), payload).toByteArray(StandardCharsets.UTF_8))

            val pb = ProcessBuilder(
                shellExecutable,
                "-NoProfile",
                "-NonInteractive",
                "-ExecutionPolicy",
                "Bypass",
                "-EncodedCommand",
                encodedScript,
            ).redirectErrorStream(false)
            pb.environment()["MIO_DEV_PAYLOAD"] = payloadB64

            val proc = pb.start()
            try {
                runInterruptible(Dispatchers.IO) {
                    val stdoutBuf = StringBuilder()
                    val stderrBuf = StringBuilder()
                    val outThread = Thread {
                        runCatching {
                            stdoutBuf.append(readBoundedAndDrain(proc.inputStream, MAX_OUTPUT_BYTES))
                        }
                    }.apply { isDaemon = true; start() }
                    val errThread = Thread {
                        runCatching {
                            stderrBuf.append(readBoundedAndDrain(proc.errorStream, MAX_OUTPUT_BYTES))
                        }
                    }.apply { isDaemon = true; start() }

                    val finished = proc.waitFor(timeoutMs, TimeUnit.MILLISECONDS)
                    if (!finished) {
                        killTree(proc)
                        throw IllegalStateException("Windows 桌面指令超时（>${timeoutMs}ms）")
                    }
                    outThread.join(1_000L)
                    errThread.join(1_000L)
                    PowerShellExecResult(
                        exitCode = proc.exitValue(),
                        stdout = stdoutBuf.toString().trim(),
                        stderr = cleanCliXml(stderrBuf.toString().trim()),
                    )
                }
            } catch (e: CancellationException) {
                killTree(proc)
                throw e
            } finally {
                if (proc.isAlive) killTree(proc)
            }
        }

    private fun readBoundedAndDrain(stream: java.io.InputStream, maxBytes: Int): String {
        val out = java.io.ByteArrayOutputStream(minOf(maxBytes, 16 * 1024))
        val buf = ByteArray(8 * 1024)
        var captured = 0
        stream.use { input ->
            while (true) {
                val n = input.read(buf)
                if (n < 0) break
                if (n == 0) continue
                val keep = minOf(n, maxBytes - captured)
                if (keep > 0) {
                    out.write(buf, 0, keep)
                    captured += keep
                }
            }
        }
        return String(out.toByteArray(), StandardCharsets.UTF_8)
    }

    private fun killTree(proc: Process) {
        runCatching { proc.toHandle().descendants().forEach { runCatching { it.destroyForcibly() } } }
        runCatching { proc.destroyForcibly() }
    }

    private fun cleanCliXml(raw: String): String {
        if (!raw.startsWith("#< CLIXML")) return raw
        val errorMatches = Regex("""<S S="Error">(.*?)</S>""").findAll(raw)
            .map { it.groupValues[1] }
            .joinToString("")
            .replace("_x000D__x000A_", "\n")
            .replace("&quot;", "\"")
            .replace("&lt;", "<")
            .replace("&gt;", ">")
            .replace("&amp;", "&")
            .trim()
        return errorMatches.ifBlank { raw }
    }

    companion object {
        private const val MAX_OUTPUT_BYTES = 4 * 1024 * 1024
    }
}

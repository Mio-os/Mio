package com.mine.mio.core.websandbox

import kotlinx.coroutines.CancellationException
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject

// 沙箱通用桥分发器：命令注册表 + 白名单分发；传输归 SandboxBridgeMount，命令语义归各业务处理器。
// 未注册 cmd 报 UNKNOWN_COMMAND；SandboxBridgeException 原样转错误回执；其他异常转 INTERNAL 不吞。
// 纯 JVM 零 Android；注册在构造/装配期、分发只读无锁。
class SandboxBridgeDispatcher {

    fun interface Command {
        suspend fun invoke(args: JsonObject): JsonElement
    }

    sealed interface Outcome {
        data class Ok(val result: JsonElement) : Outcome
        data class Err(val code: SandboxBridgeProtocol.ErrorCode, val reason: String) : Outcome
    }

    private val commands = linkedMapOf<String, Command>()

    @Volatile
    private var snapshot: Map<String, Command> = emptyMap()

    fun register(cmd: String, handler: Command) {
        commands[cmd] = handler
        snapshot = commands.toMap()
    }

    suspend fun dispatch(cmd: String, args: JsonObject): Outcome {
        val handler = snapshot[cmd]
            ?: return Outcome.Err(
                SandboxBridgeProtocol.ErrorCode.UNKNOWN_COMMAND,
                "未知桥命令：$cmd（白名单：${snapshot.keys.joinToString("、")}）",
            )
        return try {
            Outcome.Ok(handler.invoke(args))
        } catch (cancel: CancellationException) {
            throw cancel
        } catch (bridge: SandboxBridgeException) {
            Outcome.Err(bridge.code, bridge.message ?: bridge.code.wire)
        } catch (unexpected: Exception) {
            Outcome.Err(
                SandboxBridgeProtocol.ErrorCode.INTERNAL,
                "桥命令内部错误：${unexpected::class.simpleName ?: "Exception"}: ${unexpected.message ?: "无消息"}",
            )
        }
    }
}

class SandboxBridgeException(
    val code: SandboxBridgeProtocol.ErrorCode,
    message: String,
) : IllegalStateException(message)

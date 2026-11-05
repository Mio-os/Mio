package com.mine.minechat.feature.chat.message.parts.richtext.richcontent

import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject

// 富内容通用桥分发器：命令注册表 + 白名单分发；传输归 RichBridgeMount，命令语义归各处理器。
// 未注册 cmd 报 UNKNOWN_COMMAND；RichBridgeException 原样转错误回执；其他异常转 INTERNAL 不吞。
// 纯 JVM 零 Android；注册在构造期、分发只读，注册表无锁。
internal class RichBridgeDispatcher {

    // 命令处理器：入参 args 对象（缺字段自行 BAD_ARGS 报错），出参 result JSON。
    internal fun interface Command {
        suspend fun invoke(args: JsonObject): JsonElement
    }

    private val commands = linkedMapOf<String, Command>()

    // 分发结局：Ok(result) 或 Err(code, reason)——mount 层只管编码回帖。
    internal sealed interface Outcome {
        data class Ok(val result: JsonElement) : Outcome
        data class Err(val code: RichBridgeProtocol.ErrorCode, val reason: String) : Outcome
    }

    @Volatile
    private var snapshot: Map<String, Command> = emptyMap()

    fun register(cmd: String, handler: Command) {
        commands[cmd] = handler
        snapshot = commands.toMap()
    }

    fun registeredCommands(): List<String> = snapshot.keys.toList()

    suspend fun dispatch(cmd: String, args: JsonObject): Outcome {
        val handler = snapshot[cmd]
            ?: return Outcome.Err(
                RichBridgeProtocol.ErrorCode.UNKNOWN_COMMAND,
                "未知桥命令：$cmd（白名单：${snapshot.keys.joinToString("、")}）",
            )
        return try {
            Outcome.Ok(handler.invoke(args))
        } catch (bridge: RichBridgeException) {
            Outcome.Err(bridge.code, bridge.message ?: bridge.code.wire)
        } catch (unexpected: Throwable) {
            // 兜底不吞：面板可见 + 未实测路径可诊断（MineLog 归 mount 层，本层保持纯 JVM）
            Outcome.Err(
                RichBridgeProtocol.ErrorCode.INTERNAL,
                "桥命令内部错误：${unexpected::class.simpleName ?: "Throwable"}: ${unexpected.message ?: "无消息"}",
            )
        }
    }
}

// 命令层唯一异常形状（dispatch 捕获转错误回执）。
internal class RichBridgeException(
    val code: RichBridgeProtocol.ErrorCode,
    message: String,
) : IllegalStateException(message)

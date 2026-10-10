package com.mine.minechat.feature.chat.message.parts.richtext.richcontent

import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject

/**
 * 富内容**通用桥分发器**（台账 T12，2026-10-10 二轮裁定：桥公用——「随便谁都可以用」）。
 *
 * 职责刻意收窄：**命令注册表 + 白名单分发**。传输（WebView 注入/postMessage/reqId 配对）
 * 归 `RichBridgeMount`；变量语义归 `MvuBridgeCommands`。未来任何新命令面（工具调用、
 * workenv 文件桥……）= 再写一组命令类 `registerInto` 进来，本层零改动。
 *
 * 分发契约：
 *  - 未注册 cmd ⇒ [RichBridgeProtocol.ErrorCode.UNKNOWN_COMMAND]（白名单边界就在这一行）；
 *  - 命令处理器以 [RichBridgeException] 抛错 ⇒ 原样转错误回执（code + 中文 reason）；
 *  - 其他意外异常 ⇒ [RichBridgeProtocol.ErrorCode.INTERNAL]（不静默吞——面板能看见，未实测路径可诊断）。
 *
 * 纯 JVM 零 Android。注册发生在构造期（宿主 init），分发只读 ⇒ 注册表做只读快照，无锁。
 */
internal class RichBridgeDispatcher {

    /** 命令处理器：入参 = args 对象（缺字段自行 [BAD_ARGS] 报错），出参 = result JSON。 */
    internal fun interface Command {
        suspend fun invoke(args: JsonObject): JsonElement
    }

    private val commands = linkedMapOf<String, Command>()

    /** 分发结局：Ok(result) 或 Err(code, reason)——mount 层只管编码回帖，不再解读。 */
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

/** 命令层唯一异常形状（[RichBridgeDispatcher.dispatch] 捕获转错误回执）。 */
internal class RichBridgeException(
    val code: RichBridgeProtocol.ErrorCode,
    message: String,
) : IllegalStateException(message)

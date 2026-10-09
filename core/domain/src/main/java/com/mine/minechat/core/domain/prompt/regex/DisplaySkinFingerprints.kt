package com.mine.minechat.core.domain.prompt.regex

import com.mine.minechat.core.model.RegexScript
import java.security.MessageDigest

/**
 * 显示换肤的**持久指纹**（design/功能/显示换肤快照/方案.md §3.2）：把影响变换结果的输入
 * 压成可跨进程复现的摘要串，作 [DisplayRegexPartCache][feature.chat.message.DisplayRegexPartCache]
 * 键的字符串分量与磁盘快照条目的失效凭证。
 *
 * 两条指纹都只覆盖**确定性输入**（值恒定 ⇒ 指纹恒定）：
 *  - [macroStamp]：宏上下文的五值摘要（确定性宏 {{char}}/{{user}}/{{persona}}/{{model}}/{{chatId}}）。
 *    **刻意不含 messages / 时间**——{{lastMessage}}/{{timeDiff}}/{{random}} 类动态宏走「烘焙定格」
 *    语义（皮烘焙时定格，跨重启不重掷，见方案档案 D3）；改名/换模型 ⇒ 指纹变 ⇒ 全列重算。
 *  - [scriptsStamp]：脚本表**全值字段**编码摘要——增/删/改/换序/启停任一字段 ⇒ 指纹变。
 *    全字段清单见 [encodeScript]，缺任何影响变换或路由的字段 = 静默旧皮 bug。
 *
 * 实现：SHA-256 取前 16 字节十六进制（128 位，缓存键碰撞实际不可达）；纯 JVM（MessageDigest），
 * 同值恒同输出、跨进程跨设备恒同输出。
 */
object DisplaySkinFingerprints {

    /** 宏上下文指纹：五值 \u0000 定界（五值两两拼接理论可撞，定界消除）。 */
    fun macroStamp(
        assistantName: String,
        userName: String,
        persona: String,
        modelName: String,
        chatId: String,
    ): String = sha256(assistantName + '\u0000' + userName + '\u0000' + persona + '\u0000' +
        modelName + '\u0000' + chatId)

    /** 脚本表指纹：全值字段逐项定界编码后整表摘要（序敏感——换序即变）。 */
    fun scriptsStamp(scripts: List<RegexScript>): String =
        sha256(scripts.joinToString("\u0000") { encodeScript(it) })

    /**
     * 单个 part 原文内容指纹：磁盘条目记录烘焙时的原文摘要，**提升时与当前 part 内容比对**
     * ——不匹配（消息被编辑）即跳过该条（防「新原文 × 旧皮肤」的静默串皮；键的 part 分量
     * 用的是当前实例，没有这层校验就会把旧皮贴给新内容）。
     */
    fun contentStamp(content: String): String = sha256(content)

    /** 单脚本全值编码：[RegexScript] 每个字段都必须出现（data class 加字段时同步补这里）。 */
    private fun encodeScript(s: RegexScript): String = listOf(
        s.id, s.name, s.ownerAssistantId.orEmpty(), s.presetId.orEmpty(), s.groupId.orEmpty(),
        s.scope.name, s.findRegex, s.replaceString,
        s.trimStrings.joinToString("\u0001"), s.placement.joinToString("\u0001") { it.name },
        s.disabled.toString(), s.markdownOnly.toString(), s.promptOnly.toString(),
        s.substituteRegex.toString(), s.runOnEdit.toString(),
        s.minDepth.toString(), s.maxDepth.toString(),
    ).joinToString("\u0001")

    private fun sha256(text: String): String {
        val digest = MessageDigest.getInstance("SHA-256").digest(text.toByteArray(Charsets.UTF_8))
        val sb = StringBuilder(digest.size * 2)
        for (b in digest) {
            val v = b.toInt() and 0xFF
            sb.append("0123456789abcdef"[v ushr 4]).append("0123456789abcdef"[v and 0xF])
        }
        return sb.toString()
    }
}

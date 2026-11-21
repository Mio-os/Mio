package com.mine.minechat.core.domain.prompt.regex

import com.mine.minechat.core.model.RegexScript
import java.security.MessageDigest

// 显示换肤持久指纹：把影响变换结果的确定性输入压成 SHA-256 摘要（前 16 字节十六进制），
// 作显示缓存键分量与磁盘快照条目的失效凭证；改名/换模型/脚本表任一字段变动 ⇒ 指纹变 ⇒ 重算。
object DisplaySkinFingerprints {

    // 宏上下文指纹：五值 \u0000 定界摘要（只含确定性宏，不含 messages/时间）
    fun macroStamp(
        assistantName: String,
        userName: String,
        persona: String,
        modelName: String,
        chatId: String,
    ): String = sha256(assistantName + '\u0000' + userName + '\u0000' + persona + '\u0000' +
        modelName + '\u0000' + chatId)

    // 脚本表指纹：全值字段逐项定界编码后整表摘要（序敏感）
    fun scriptsStamp(scripts: List<RegexScript>): String =
        sha256(scripts.joinToString("\u0000") { encodeScript(it) })

    // 单个 part 原文内容指纹：提升时与当前 part 内容比对，不匹配即跳过该条（防旧皮贴新内容）
    fun contentStamp(content: String): String = sha256(content)

    // 单脚本全值编码：RegexScript 每个字段都必须出现（加字段时同步补这里）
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

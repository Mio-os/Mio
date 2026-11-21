package com.mine.minechat.core.skill

// SKILL.md frontmatter 解析与模板（Agent Skills 开放标准的宽容子集）：
// 必填 name + description（单层 key: value，不解析嵌套 YAML）；未知字段一律忽略（社区包私有字段不挡道）；
// 结构不符 / 缺必填 = 整条丢弃（null），绝不静默放行半残技能。
object SkillFrontmatter {

    const val FILE_NAME = "SKILL.md"
    const val DESCRIPTION_MAX_CHARS = 1024

    data class Parsed(
        val name: String,
        val description: String,
        // 闭合 --- 之后的正文（trim）
        val body: String,
    )

    // 解析：首行必须恰为 ---（容 \r），到下一条 --- 闭合；闭合后为正文
    fun parse(text: String): Parsed? {
        val lines = text.split("\n")
        if (lines.isEmpty() || lines.first().trimEnd('\r') != "---") return null
        val closeIndex = lines.indexOfFirst { it.trimEnd('\r') == "---" && it !== lines.first() }
        if (closeIndex <= 0) return null
        var name: String? = null
        var description: String? = null
        for (i in 1 until closeIndex) {
            val line = lines[i].trimEnd('\r')
            val colon = line.indexOf(':')
            if (colon <= 0) continue
            val key = line.substring(0, colon).trim()
            val value = line.substring(colon + 1).trim()
            when (key) {
                "name" -> name = value.takeIf { it.isNotEmpty() }
                "description" -> description = value.takeIf { it.isNotEmpty() }
                else -> Unit // 宽容：私有字段（when_to_use/paths/license…）一律忽略
            }
        }
        val n = name ?: return null
        val d = (description ?: return null).take(DESCRIPTION_MAX_CHARS)
        val body = lines.drop(closeIndex + 1).joinToString("\n").trim()
        return Parsed(n, d, body)
    }

    // 新建模板：frontmatter + 引导正文（用户创建后可自由编辑）
    fun template(name: String, description: String): String = buildString {
        appendLine("---")
        appendLine("name: $name")
        appendLine("description: $description")
        appendLine("---")
        appendLine()
        appendLine("<!-- 在这里写技能指令：什么时候用、怎么做、注意事项。 -->")
        appendLine("<!-- 附属资料放 references/，可运行脚本放 scripts/，模板数据放 assets/。 -->")
    }

    // 编目摘要行（skill_list 输出 + 未来 L1 目录注入共用形态）
    fun catalogLine(name: String, description: String): String = "$name：$description"
}

package com.mine.minechat.core.workenv.filecore

/**
 * 精确替换补丁器（`workenv_edit_file` 的语义核心）：`old_text` **逐字匹配**（非正则），
 * 匹配数 ≠ 1 且未开 replace_all 一律拒绝并报数——宁可不改，不可改错地方。
 */
object EditPatcher {

    /** 统计逐字出现次数（不重叠，从左到右）。 */
    fun countMatches(text: String, oldText: String): Int {
        if (oldText.isEmpty()) return 0
        var count = 0
        var index = text.indexOf(oldText)
        while (index >= 0) {
            count++
            index = text.indexOf(oldText, index + oldText.length)
        }
        return count
    }

    /**
     * 应用替换，返回新全文。
     * @throws WorkEnvFileException old_text 为空 / 0 匹配 / 多匹配且未开 replaceAll（消息含匹配数）。
     */
    fun apply(text: String, oldText: String, newText: String, replaceAll: Boolean): String {
        if (oldText.isEmpty()) throw WorkEnvFileException("old_text 不能为空（整文件覆盖请用 write_file）")
        val count = countMatches(text, oldText)
        if (count == 0) throw WorkEnvFileException("old_text 在文件中没有匹配（须逐字一致，含空白与换行）")
        if (count > 1 && !replaceAll) {
            throw WorkEnvFileException("old_text 匹配到 $count 处：请补充上下文使其唯一，或使用 replace_all=true 全部替换")
        }
        return if (replaceAll) text.replace(oldText, newText) else text.replaceFirst(oldText, newText)
    }
}

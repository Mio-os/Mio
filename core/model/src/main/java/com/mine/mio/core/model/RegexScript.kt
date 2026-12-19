package com.mine.mio.core.model

import kotlinx.serialization.Serializable

// 纯显示正则脚本：仅在 UI 渲染气泡/推理块前做文本换肤，绝不修改发给模型的提示词与落库原文。
@Serializable
data class RegexScript(
    val id: String = "",
    val name: String,
    // null = 全局正则组；非 null = 助手私有正则组（owner_assistant_id）
    val ownerAssistantId: String? = null,
    // 归属的正则组 id（随组同生共死）
    val groupId: String? = null,
    val scope: RegexScope = RegexScope.GLOBAL,
    // 查找正则（支持 /pattern/flags 与裸 pattern）
    val findRegex: String,
    // 替换串（支持 $1/$<name>/{{match}}）
    val replaceString: String = "",
    // 仅对捕获组生效的裁剪串（对应 trim_strings_json）
    val trimStrings: List<String> = emptyList(),
    // 生效显示位置（用户输入 / AI 输出 / 推理块）
    val placement: List<RegexPlacement> = emptyList(),
    val disabled: Boolean = false,
    // 显示深度闭区间（最新消息 = 0；null = 不限）
    val minDepth: Int? = null,
    val maxDepth: Int? = null,
    val sortOrder: Int = -1,
)

// 正则作用域：全局共享组 / 助手私有
enum class RegexScope(val code: Int) {
    GLOBAL(0),
    SCOPED(1);

    companion object {
        fun fromCode(code: Int): RegexScope = entries.firstOrNull { it.code == code } ?: GLOBAL
    }
}

// 纯显示正则生效位置（code 兼容历史存储整数数组）
enum class RegexPlacement(val code: Int) {
    // 1 用户消息气泡
    USER_INPUT(1),

    // 2 AI 回复气泡
    AI_OUTPUT(2),

    // 6 推理块（thinking / reasoning）
    REASONING(6);

    companion object {
        // 整数 → 枚举；已退役值（0/3/4/5）返回 null 由调用方丢弃
        fun fromCode(code: Int): RegexPlacement? = entries.firstOrNull { it.code == code }
    }
}

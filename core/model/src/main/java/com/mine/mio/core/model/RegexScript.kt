package com.mine.mio.core.model

import kotlinx.serialization.Serializable

// 正则脚本（ST regex extension）：对提示词 / 消息做查找替换；三来源（预设内置/全局/助手级）用列区分
// 组概念仅存在于全局级（groupId 归属 RegexGroup）；placement 决定在管线哪一步生效
@Serializable
data class RegexScript(
    val id: String,
    val name: String,
    // null=全局；非 null=该助手私有（owner_assistant_id）
    val ownerAssistantId: String? = null,
    // 非 null=预设内置正则（preset_id）
    val presetId: String? = null,
    // 非 null=归属的全局正则组（仅 scope=GLOBAL 时有值；随组同生共死）
    val groupId: String? = null,
    val scope: RegexScope = RegexScope.GLOBAL,
    // 查找正则（ST findRegex，支持 /pattern/flags 与裸 pattern）
    val findRegex: String,
    // 替换串（支持 $1/$<name>/{{match}}）
    val replaceString: String = "",
    // 仅对捕获组生效的裁剪串（对应 trim_strings_json）
    val trimStrings: List<String> = emptyList(),
    // 生效位置（对应 placement_json）
    val placement: List<RegexPlacement> = emptyList(),
    val disabled: Boolean = false,
    val markdownOnly: Boolean = false,
    val promptOnly: Boolean = false,
    // 替换串本身也当正则解析（ST substituteRegex）
    val substituteRegex: Boolean = false,
    val runOnEdit: Boolean = true,
    // 深度下限（可空=不限），对齐 ST minDepth
    val minDepth: Int? = null,
    val maxDepth: Int? = null,
    val sortOrder: Int = -1,
)

// 正则作用域（对齐 regex_engine.py SCOPE）；存库存 .name 字符串，code 仅备用
enum class RegexScope(val code: Int) {
    // 0 全局（对所有引用它的助手生效）
    GLOBAL(0),

    // 1 助手级（仅对 owner 助手生效）
    SCOPED(1),

    // 2 预设内置（随预设生灭）
    PRESET(2);

    companion object {
        fun fromCode(code: Int): RegexScope = entries.firstOrNull { it.code == code } ?: GLOBAL
    }
}

// 正则生效位置（对齐 regex_engine.py PLACEMENT_NAME）；存库为整数数组 JSON，code 即 ST placement 值
enum class RegexPlacement(val code: Int) {
    // 1 用户输入（管线 early 正则，世界书扫描前）
    USER_INPUT(1),

    // 2 AI 输出（管线 early 正则）
    AI_OUTPUT(2),

    // 3 斜杠命令 / STscript
    SLASH(3),

    // 5 世界书条目注入时（需配合 promptOnly）
    WORLD_INFO(5),

    // 6 推理块（reasoning）
    REASONING(6);

    companion object {
        // 整数 → 枚举；未知值（如废弃的 0/4）返回 null，由调用方丢弃
        fun fromCode(code: Int): RegexPlacement? = entries.firstOrNull { it.code == code }
    }
}

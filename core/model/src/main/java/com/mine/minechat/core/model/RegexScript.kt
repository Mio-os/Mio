package com.mine.minechat.core.model

/**
 * 正则脚本（SillyTavern regex extension）：对提示词 / 消息做查找替换。
 *
 * 归一化存储（见 design/功能/ST组装管线/方案.md §3.3）：单表 `regex_scripts`。三来源用列区分（§3.5）：
 *  - 预设内置：[presetId] 非 null + [scope]=PRESET；
 *  - 全局：[ownerAssistantId]=null + [scope]=GLOBAL（助手经连接表 `assistant_regex_script` 引用）；
 *  - 助手级：[ownerAssistantId]=该助手 + [scope]=SCOPED（受助手 regexEnabled 总开关控制）。
 *
 * 组概念仅存在于全局级：全局脚本经 [groupId] 归属 [RegexGroup]（删组级联删组内脚本）；
 * 助手级 / 预设级跟宿主走，不建组。
 *
 * [disabled] 是脚本级开关（合并后 filter(!disabled)）；[markdownOnly]/[promptOnly] 构成 ephemerality 四象限
 * （见方案.md §5 坑点 7，regex_engine.py 文件头）。[placement] 决定在管线哪一步生效（见 [RegexPlacement]）。
 */
data class RegexScript(
    val id: String,
    val name: String,
    /** null=全局；非 null=该助手私有（owner_assistant_id）。 */
    val ownerAssistantId: String? = null,
    /** 非 null=预设内置正则（preset_id，scope 应为 PRESET）。 */
    val presetId: String? = null,
    /** 非 null=归属的全局正则组（group_id，仅 scope=GLOBAL 时有值；随组同生共死）。 */
    val groupId: String? = null,
    val scope: RegexScope = RegexScope.GLOBAL,
    /** 查找正则（ST findRegex，支持 /pattern/flags 与裸 pattern，见 regex_engine.py _parse_pattern）。 */
    val findRegex: String,
    /** 替换串（支持 $1/$<name>/{{match}}，见 regex_engine.py run）。 */
    val replaceString: String = "",
    /** 仅对捕获组生效的裁剪串（值对象，对应 trim_strings_json）。 */
    val trimStrings: List<String> = emptyList(),
    /** 生效位置（值对象，对应 placement_json，如 [1,2,5]）。 */
    val placement: List<RegexPlacement> = emptyList(),
    val disabled: Boolean = false,
    val markdownOnly: Boolean = false,
    val promptOnly: Boolean = false,
    /** 替换串本身也当正则解析（ST substituteRegex）。 */
    val substituteRegex: Boolean = false,
    val runOnEdit: Boolean = true,
    /** 深度下限（可空=不限），对齐 ST minDepth。 */
    val minDepth: Int? = null,
    val maxDepth: Int? = null,
)

/**
 * 正则作用域（对齐 regex_engine.py `SCOPE = {GLOBAL:0, SCOPED:1, PRESET:2}`）。
 * 存库存 `.name` 字符串（regex_scripts.scope TEXT），[code] 仅备用。
 */
enum class RegexScope(val code: Int) {
    /** 0 全局（对所有引用它的助手生效）。 */
    GLOBAL(0),

    /** 1 助手级（仅对 owner 助手生效）。 */
    SCOPED(1),

    /** 2 预设内置（随预设生灭）。 */
    PRESET(2);

    companion object {
        fun fromCode(code: Int): RegexScope = entries.firstOrNull { it.code == code } ?: GLOBAL
    }
}

/**
 * 正则生效位置（对齐 regex_engine.py `PLACEMENT_NAME`）。
 * 存库为整数数组 JSON（placement_json）；[code] 即 ST placement 值。0=MD_DISPLAY 已废弃，不建模。
 */
enum class RegexPlacement(val code: Int) {
    /** 1 用户输入（管线 early 正则，世界书扫描前）。 */
    USER_INPUT(1),

    /** 2 AI 输出（管线 early 正则）。 */
    AI_OUTPUT(2),

    /** 3 斜杠命令 / STscript。 */
    SLASH(3),

    /** 5 世界书条目注入时（需配合 promptOnly）。 */
    WORLD_INFO(5),

    /** 6 推理块（reasoning）。 */
    REASONING(6);

    companion object {
        /** 整数 → 枚举；未知值（如废弃的 0/4）返回 null，由调用方丢弃。 */
        fun fromCode(code: Int): RegexPlacement? = entries.firstOrNull { it.code == code }
    }
}

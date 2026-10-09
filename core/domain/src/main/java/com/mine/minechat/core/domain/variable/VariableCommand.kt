package com.mine.minechat.core.domain.variable

/**
 * 一条变量更新命令（照抄 MVU `Command` 接口的字段：type / full_match / args / reason，
 * 见 `update_variables.ts:348-353`）。
 *
 * [args] 是**未求值的原始参数串**（已按顶层逗号切分并 `trim`）—— 求值发生在执行层
 * （[ValueEvaluator]），与 MVU 一致：`extractCommands` 只切参数，`parseCommandValue` 到执行时才跑。
 */
data class VariableCommand(
    val type: VariableCommandType,
    /** 原文片段（含注释），用于回写 `raw_update` 之外的定位与报错。 */
    val fullMatch: String,
    val args: List<String>,
    /** `;` 之后的 `//注释`，MVU 用它当显示原因（`update_variables.ts:517-524`）；JSONPatch 来源的固定为 `json_patch`。 */
    val reason: String = "",
    /**
     * 命令在原文里的起始偏移（MVU 用 `start` 排序，`update_variables.ts:566-569`）。
     * 脚本式命令取 `_.xxx(` 的起点；JSONPatch 来源的取**补丁块内容的起点**。
     * 用途只有一个但不可省：一条消息里同时有 `<JsonPatch>` 与脚本命令时，**执行顺序必须回原文序**
     * （`_.set` 与 `_.add` 对同一路径的先后会改变结果）。
     */
    val sourceIndex: Int = 0,
)

/**
 * 命令字面量（MVU `CommandNames`，`update_variables.ts:340`）。
 *
 * [literal] 是源码里的写法，也是 JSONPatch 映射的目标；`move` 只由 JSONPatch 方言产生，
 * 脚本式命令里不存在（`extractCommands` 的扫描正则不含 move）。
 */
enum class VariableCommandType(val literal: String) {
    Set("set"),
    Insert("insert"),
    Assign("assign"),
    Remove("remove"),
    Unset("unset"),
    Delete("delete"),
    Add("add"),
    Move("move"),
    ;

    companion object {
        fun of(literal: String): VariableCommandType? = entries.firstOrNull { it.literal == literal }
    }
}
package com.mine.minechat.core.model

/**
 * 一条消息的变量更新结局（落库 `message_variable.update_status`，**字面量 = 枚举名**）。
 *
 * 为什么非要分状态：「AI 没吐更新块」是**正常**（该楼沿用上层快照），「吐了但解析失败」是**事故**
 * —— 两者在数据上都表现为「变量没变」，不区分就无法排查，也无法决定逐楼重演要不要覆盖该楼。
 *
 * ⚠ 枚举名是**存量数据契约**（`VariableUpdateStatusContractTest` 焊死字面量）：改名 ⇒ 库中已有行
 * 变成回读不出的字面量，而映射侧 `runCatching{valueOf}` 会把它**静默降级成 [NoCommands]** = 事故被
 * 伪装成正常。真要改名必须同时写改写存量行的迁移，届时改契约测试即为**有意**动作。
 *
 * 设计权威 → `design/功能/MVU变量/方案.md` §1 D7。
 */
enum class VariableUpdateStatus {
    /** 该楼做了 `[initvar]` 初始化一次性写入（首次铺初值）。 */
    Initialized,

    /** 解析成功且**全部**命令都执行成功（至少 1 条）。 */
    Ok,

    /**
     * 有命令执行成功，但**至少一条被拒**（路径不存在、目标是原语、值无法求值……）。
     *
     * 为什么要单独一档而不是并入 [ParseError]：MVU 的原生行为是「跳过这一条、继续跑后面的」
     * （`update_variables.ts:869-880` 的 `outError` + `continue`），**不是整批回滚**。若本端把
     * 「19 条成功 + 1 条失败」记成 ParseError，就会与 MVU 的可观察结果（状态栏确实前进了 19 项）
     * 矛盾，重演时也无从判断到底该覆盖哪几项。失败原因逐条记在 `raw_update` 侧的诊断里。
     */
    Partial,

    /** 正文里没有任何 `<UpdateVariable>`/`<JsonPatch>` 块**也没扫到脚本式命令** —— **正常态**，该楼沿用最近祖先快照，不是失败。 */
    NoCommands,

    /** 有块（或有命令）但**一条都没执行成功**，或上一份快照损坏 —— **事故**：留痕可见，且**不写入新快照**。 */
    ParseError,

    /** 被清理掏空（只在稀疏快照策略下出现；本行仍是锚点，不再算数据）。 */
    Cleared,
}
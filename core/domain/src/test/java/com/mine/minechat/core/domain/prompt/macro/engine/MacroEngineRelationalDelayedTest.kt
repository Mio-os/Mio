package com.mine.minechat.core.domain.prompt.macro.engine

import kotlin.test.Test
import kotlin.test.assertEquals

// 关系型移植：Delayed Argument Resolution 7 例——{{if}} 延迟参数求值下未选中分支的 {{setvar}} 不执行。
// 期望值逐字取自收割证据；每测注入新鲜 MapVariableStore 做隔离（替代 ST 全局变量表）。
class MacroEngineRelationalDelayedTest {

    // 注入隔离变量仓库（ST 中 setvar 落 ctx.variables.local）。
    private fun evaluateWithStore(input: String, local: MapVariableStore): String {
        val registry = RelationalHarness.builtinRegistry()
        val env = MacroEnvBuilder.buildFromRawEnv(
            MacroEnvRawContext(content = input, variables = MacroVariableStores(local, MapVariableStore())),
        )
        return MacroEngine(registry).evaluate(input, env)
    }

    @Test
    fun setvarInFalseBranchNotExecuted() {
        val local = MapVariableStore()
        evaluateWithStore("{{if 0}}{{setvar::dt::should-not-set}}{{/if}}", local)
        assertEquals("", local.get("dt")) // 分支未选中 → 未写入（get 缺失 → ''，同 ST del 后 get）
    }

    @Test
    fun setvarInTrueBranchExecuted() {
        val local = MapVariableStore()
        evaluateWithStore("{{if 1}}{{setvar::dt::was-set}}{{/if}}", local)
        assertEquals("was-set", local.get("dt"))
    }

    @Test
    fun onlyChosenElseBranchSetvarExecuted() {
        val local = MapVariableStore()
        evaluateWithStore("{{if 0}}{{setvar::dt::then-branch}}{{else}}{{setvar::dt::else-branch}}{{/if}}", local)
        assertEquals("else-branch", local.get("dt"))
    }

    @Test
    fun onlyChosenThenBranchSetvarExecuted() {
        val local = MapVariableStore()
        evaluateWithStore("{{if 1}}{{setvar::dt::then-branch}}{{else}}{{setvar::dt::else-branch}}{{/if}}", local)
        assertEquals("then-branch", local.get("dt"))
    }

    @Test
    fun multipleSetvarsExecuteOnlyInChosenBranch() {
        val local = MapVariableStore()
        evaluateWithStore(
            "{{if 0}}{{setvar::dt_a::wrong}}{{setvar::dt_b::wrong}}" +
                "{{else}}{{setvar::dt_a::right}}{{setvar::dt_b::right}}{{/if}}",
            local,
        )
        assertEquals("a=right,b=right", "a=${local.get("dt_a")},b=${local.get("dt_b")}")
    }

    @Test
    fun nestedIfWithDelayedResolution() {
        val local = MapVariableStore()
        // 外层 if 真、内层 if 假 → 内层走 else
        evaluateWithStore(
            "{{if 1}}{{setvar::dt_outer::yes}}" +
                "{{if 0}}{{setvar::dt_inner::wrong}}{{else}}{{setvar::dt_inner::correct}}{{/if}}{{/if}}",
            local,
        )
        assertEquals("outer=yes,inner=correct", "outer=${local.get("dt_outer")},inner=${local.get("dt_inner")}")
    }

    @Test
    fun variableShorthandConditionWithDelayedResolution() {
        val local = MapVariableStore()
        local.set("dt_flag", "") // e2e :3221 预置 falsy 条件变量
        evaluateWithStore("{{if .dt_flag}}{{setvar::dt_result::truthy}}{{else}}{{setvar::dt_result::falsy}}{{/if}}", local)
        assertEquals("falsy", local.get("dt_result"))
    }
}

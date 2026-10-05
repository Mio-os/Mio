# 宏引擎关系型用例(harvest 非 golden 清单)

> 自动生成于 2026-09-14T15:08:49.539Z · 来源:ST 官方 e2e 对活体 ST 1.18.0(127.0.0.1:8000)重放,双跑对比。
> 这些用例不能直接固化 input→output golden(非确定/多步状态/异常),Kotlin 测试层按各自「移植要点」手工移植,禁止手推期望值。

- 引擎 golden:276 条(macro_engine_golden.json)
- Lexer golden:74 条(macro_lexer_golden.json)
- 本清单:46 条

## relational(39)

> 移植要点:多步/内联上下文操纵 — 按 e2e 源码在 Kotlin 单测内重建同等序列

### [engine] MacroEngine > Arity errors > should not resolve list-bounded macro when called outside list bounds

- 原因:2 次 evaluate — 有状态多步序列,手工移植
- run1 输入:`null` , `A {{test-list-bounds::base}} B {{test-list-bounds::base::x::y::z}}`
- run1 输出:`null` , `A {{test-list-bounds::base}} B {{test-list-bounds::base::x::y::z}}`
- run1 断言:toBe(actual=A {{test-list-bounds::base}} B {{test-list-bounds::base::x::y::z}}, expected=A {{test-list-bounds::base}} B {{test-list-bounds::base::x::y::z}}) ✓;toBe(actual=2, expected=2) ✓
- run2 输入:`null` , `A {{test-list-bounds::base}} B {{test-list-bounds::base::x::y::z}}`
- run2 输出:`null` , `A {{test-list-bounds::base}} B {{test-list-bounds::base::x::y::z}}`
- run2 断言:toBe(actual=A {{test-list-bounds::base}} B {{test-list-bounds::base::x::y::z}}, expected=A {{test-list-bounds::base}} B {{test-list-bounds::base::x::y::z}}) ✓;toBe(actual=2, expected=2) ✓

### [engine] MacroEngine > Type validation > should not resolve strict typed macro when argument type is invalid

- 原因:2 次 evaluate — 有状态多步序列,手工移植
- run1 输入:`null` , `Value: {{test-int-strict::abc}}`
- run1 输出:`null` , `Value: {{test-int-strict::abc}}`
- run1 断言:toBe(actual=Value: {{test-int-strict::abc}}, expected=Value: {{test-int-strict::abc}}) ✓;toBeTruthy(actual=true, expected=undefined) ✓
- run2 输入:`null` , `Value: {{test-int-strict::abc}}`
- run2 输出:`null` , `Value: {{test-int-strict::abc}}`
- run2 断言:toBe(actual=Value: {{test-int-strict::abc}}, expected=Value: {{test-int-strict::abc}}) ✓;toBeTruthy(actual=true, expected=undefined) ✓

### [engine] MacroEngine > Type validation > should resolve non-strict typed macro when argument type is invalid but still log warning

- 原因:2 次 evaluate — 有状态多步序列,手工移植
- run1 输入:`null` , `Value: {{test-int-nonstrict::abc}}`
- run1 输出:`null` , `Value: #abc#`
- run1 断言:toBe(actual=Value: #abc#, expected=Value: #abc#) ✓;toBeTruthy(actual=true, expected=undefined) ✓
- run2 输入:`null` , `Value: {{test-int-nonstrict::abc}}`
- run2 输出:`null` , `Value: #abc#`
- run2 断言:toBe(actual=Value: #abc#, expected=Value: #abc#) ✓;toBeTruthy(actual=true, expected=undefined) ✓

### [engine] MacroEngine > Deterministic pick macro > should return stable results for the same chat and content

- 原因:3 次 evaluate — 有状态多步序列,手工移植
- run1 输入:`123456` , `Choices: {{pick::red::green::blue}}, {{pick::red::green::blue}}.` , `Choices: {{pick::red::green::blue}}, {{pick::red::green::blue}}.`
- run1 输出:`null` , `Choices: red, green.` , `Choices: red, green.`
- run1 断言:toBe(actual=Choices: red, green., expected=Choices: red, green.) ✓;not.toBeNull(actual=["Choices: red, green.","red","green"], expected=undefined) ✓;toBeTruthy(actual=true, expected=undefined) ✓;toBeTruthy(actual=true, expected=undefined) ✓
- run2 输入:`123456` , `Choices: {{pick::red::green::blue}}, {{pick::red::green::blue}}.` , `Choices: {{pick::red::green::blue}}, {{pick::red::green::blue}}.`
- run2 输出:`null` , `Choices: red, green.` , `Choices: red, green.`
- run2 断言:toBe(actual=Choices: red, green., expected=Choices: red, green.) ✓;not.toBeNull(actual=["Choices: red, green.","red","green"], expected=undefined) ✓;toBeTruthy(actual=true, expected=undefined) ✓;toBeTruthy(actual=true, expected=undefined) ✓

### [engine] MacroEngine > Deterministic pick macro > should use different seeds for identical picks at different positions

- 原因:3 次 evaluate — 有状态多步序列,手工移植
- run1 输入:`123456` , `null` , `null`
- run1 输出:`null` , `null` , `seed:123456-5821745875992366-0|pick:B###seed:123456-5821745875992366-28|pick:B`
- run1 断言:toBe(actual=2, expected=2) ✓;toBeTruthy(actual=123456-5821745875992366-0, expected=undefined) ✓;toBeTruthy(actual=123456-5821745875992366-28, expected=undefined) ✓;not.toBe(actual=123456-5821745875992366-0, expected=123456-5821745875992366-28) ✓;toBeTruthy(actual=true, expected=undefined) ✓;toBeTruthy(actual=true, expected=undefined) ✓
- run2 输入:`123456` , `null` , `null`
- run2 输出:`null` , `null` , `seed:123456-5821745875992366-0|pick:B###seed:123456-5821745875992366-28|pick:B`
- run2 断言:toBe(actual=2, expected=2) ✓;toBeTruthy(actual=123456-5821745875992366-0, expected=undefined) ✓;toBeTruthy(actual=123456-5821745875992366-28, expected=undefined) ✓;not.toBe(actual=123456-5821745875992366-0, expected=123456-5821745875992366-28) ✓;toBeTruthy(actual=true, expected=undefined) ✓;toBeTruthy(actual=true, expected=undefined) ✓

### [engine] MacroEngine > Deterministic pick macro > should use different seeds for identical picks inside different scoped macros at the same offset

- 原因:3 次 evaluate — 有状态多步序列,手工移植
- run1 输入:`123456` , `null` , `null`
- run1 输出:`null` , `null` , `seed:123456-6285333933184955-17|pick:C###seed:123456-6285333933184955-71|pick:C`
- run1 断言:toBe(actual=2, expected=2) ✓;toBeTruthy(actual=123456-6285333933184955-17, expected=undefined) ✓;toBeTruthy(actual=123456-6285333933184955-71, expected=undefined) ✓;not.toBe(actual=123456-6285333933184955-17, expected=123456-6285333933184955-71) ✓
- run2 输入:`123456` , `null` , `null`
- run2 输出:`null` , `null` , `seed:123456-6285333933184955-17|pick:C###seed:123456-6285333933184955-71|pick:C`
- run2 断言:toBe(actual=2, expected=2) ✓;toBeTruthy(actual=123456-6285333933184955-17, expected=undefined) ✓;toBeTruthy(actual=123456-6285333933184955-71, expected=undefined) ✓;not.toBe(actual=123456-6285333933184955-17, expected=123456-6285333933184955-71) ✓

### [engine] MacroEngine > Deterministic pick macro > should use different seeds for identical picks in inline arguments

- 原因:3 次 evaluate — 有状态多步序列,手工移植
- run1 输入:`123456` , `null` , `null`
- run1 输出:`null` , `null` , `seed:123456-6369276385346782-17|pick:A###seed:123456-6369276385346782-62|pick:C`
- run1 断言:toBe(actual=2, expected=2) ✓;toBeTruthy(actual=123456-6369276385346782-17, expected=undefined) ✓;toBeTruthy(actual=123456-6369276385346782-62, expected=undefined) ✓;not.toBe(actual=123456-6369276385346782-17, expected=123456-6369276385346782-62) ✓
- run2 输入:`123456` , `null` , `null`
- run2 输出:`null` , `null` , `seed:123456-6369276385346782-17|pick:A###seed:123456-6369276385346782-62|pick:C`
- run2 断言:toBe(actual=2, expected=2) ✓;toBeTruthy(actual=123456-6369276385346782-17, expected=undefined) ✓;toBeTruthy(actual=123456-6369276385346782-62, expected=undefined) ✓;not.toBe(actual=123456-6369276385346782-17, expected=123456-6369276385346782-62) ✓

### [engine] MacroEngine > Deterministic pick macro > should maintain stability across evaluations for picks in scoped content

- 原因:2 次 evaluate — 有状态多步序列,手工移植
- run1 输入:`123456` , `null`
- run1 输出:`null` , `["X","X"]`
- run1 断言:toBe(actual=X, expected=X) ✓;toBeTruthy(actual=true, expected=undefined) ✓
- run2 输入:`123456` , `null`
- run2 输出:`null` , `["X","X"]`
- run2 断言:toBe(actual=X, expected=X) ✓;toBeTruthy(actual=true, expected=undefined) ✓

### [engine] MacroEngine > Deterministic pick macro > should use different seeds for identical picks inside different if blocks (delayArgResolution)

- 原因:3 次 evaluate — 有状态多步序列,手工移植
- run1 输入:`123456` , `null` , `null`
- run1 输出:`null` , `null` , `seed:123456-5594841081697265-0|pick:A###seed:123456-5594841081697265-46|pick:C`
- run1 断言:toBe(actual=2, expected=2) ✓;toBeTruthy(actual=123456-5594841081697265-0, expected=undefined) ✓;toBeTruthy(actual=123456-5594841081697265-46, expected=undefined) ✓;not.toBe(actual=123456-5594841081697265-0, expected=123456-5594841081697265-46) ✓
- run2 输入:`123456` , `null` , `null`
- run2 输出:`null` , `null` , `seed:123456-5594841081697265-0|pick:A###seed:123456-5594841081697265-46|pick:C`
- run2 断言:toBe(actual=2, expected=2) ✓;toBeTruthy(actual=123456-5594841081697265-0, expected=undefined) ✓;toBeTruthy(actual=123456-5594841081697265-46, expected=undefined) ✓;not.toBe(actual=123456-5594841081697265-0, expected=123456-5594841081697265-46) ✓

### [engine] MacroEngine > Deterministic pick macro > should maintain stability for picks inside if blocks across evaluations

- 原因:2 次 evaluate — 有状态多步序列,手工移植
- run1 输入:`123456` , `null`
- run1 输出:`null` , `["X","X"]`
- run1 断言:toBe(actual=X, expected=X) ✓;toBeTruthy(actual=true, expected=undefined) ✓
- run2 输入:`123456` , `null`
- run2 输出:`null` , `["X","X"]`
- run2 断言:toBe(actual=X, expected=X) ✓;toBeTruthy(actual=true, expected=undefined) ✓

### [engine] MacroEngine > Dynamic macros > String value dynamic macros > should resolve dynamic macro with string value

- 原因:内联 page.evaluate(直接操纵 ST 上下文),按源码手工移植
- run1 输入:`null`
- run1 输出:`Test: hello world`
- run1 断言:toBe(actual=Test: hello world, expected=Test: hello world) ✓
- run2 输入:`null`
- run2 输出:`Test: hello world`
- run2 断言:toBe(actual=Test: hello world, expected=Test: hello world) ✓

### [engine] MacroEngine > Dynamic macros > String value dynamic macros > should resolve dynamic macro with numeric value converted to string

- 原因:内联 page.evaluate(直接操纵 ST 上下文),按源码手工移植
- run1 输入:`null`
- run1 输出:`Value: 42`
- run1 断言:toBe(actual=Value: 42, expected=Value: 42) ✓
- run2 输入:`null`
- run2 输出:`Value: 42`
- run2 断言:toBe(actual=Value: 42, expected=Value: 42) ✓

### [engine] MacroEngine > Dynamic macros > Handler function dynamic macros > should resolve dynamic macro with handler function

- 原因:内联 page.evaluate(直接操纵 ST 上下文),按源码手工移植
- run1 输入:`null`
- run1 输出:`Result: handler result`
- run1 断言:toBe(actual=Result: handler result, expected=Result: handler result) ✓
- run2 输入:`null`
- run2 输出:`Result: handler result`
- run2 断言:toBe(actual=Result: handler result, expected=Result: handler result) ✓

### [engine] MacroEngine > Dynamic macros > Handler function dynamic macros > should pass execution context to handler function

- 原因:内联 page.evaluate(直接操纵 ST 上下文),按源码手工移植
- run1 输入:`null`
- run1 输出:`name=dyn, content=full content here`
- run1 断言:toBe(actual=name=dyn, content=full content here, expected=name=dyn, content=full content here) ✓
- run2 输入:`null`
- run2 输出:`name=dyn, content=full content here`
- run2 断言:toBe(actual=name=dyn, content=full content here, expected=name=dyn, content=full content here) ✓

### [engine] MacroEngine > Dynamic macros > MacroDefinitionOptions dynamic macros > should resolve dynamic macro with MacroDefinitionOptions

- 原因:内联 page.evaluate(直接操纵 ST 上下文),按源码手工移植
- run1 输入:`null`
- run1 输出:`Hello from options!`
- run1 断言:toBe(actual=Hello from options!, expected=Hello from options!) ✓
- run2 输入:`null`
- run2 输出:`Hello from options!`
- run2 断言:toBe(actual=Hello from options!, expected=Hello from options!) ✓

### [engine] MacroEngine > Dynamic macros > MacroDefinitionOptions dynamic macros > should support unnamed arguments in dynamic macro with options

- 原因:内联 page.evaluate(直接操纵 ST 上下文),按源码手工移植
- run1 输入:`null`
- run1 输出:`Hello, World!`
- run1 断言:toBe(actual=Hello, World!, expected=Hello, World!) ✓
- run2 输入:`null`
- run2 输出:`Hello, World!`
- run2 断言:toBe(actual=Hello, World!, expected=Hello, World!) ✓

### [engine] MacroEngine > Dynamic macros > MacroDefinitionOptions dynamic macros > should support multiple unnamed arguments in dynamic macro

- 原因:内联 page.evaluate(直接操纵 ST 上下文),按源码手工移植
- run1 输入:`null`
- run1 输出:`[hello]`
- run1 断言:toBe(actual=[hello], expected=[hello]) ✓
- run2 输入:`null`
- run2 输出:`[hello]`
- run2 断言:toBe(actual=[hello], expected=[hello]) ✓

### [engine] MacroEngine > Dynamic macros > MacroDefinitionOptions dynamic macros > should support optional arguments in dynamic macro

- 原因:内联 page.evaluate(直接操纵 ST 上下文),按源码手工移植
- run1 输入:`null`
- run1 输出:`{"result1":"Hello, World!","result2":"Hi, World!"}`
- run1 断言:toBe(actual=Hello, World!, expected=Hello, World!) ✓;toBe(actual=Hi, World!, expected=Hi, World!) ✓
- run2 输入:`null`
- run2 输出:`{"result1":"Hello, World!","result2":"Hi, World!"}`
- run2 断言:toBe(actual=Hello, World!, expected=Hello, World!) ✓;toBe(actual=Hi, World!, expected=Hi, World!) ✓

### [engine] MacroEngine > Dynamic macros > MacroDefinitionOptions dynamic macros > should support list arguments in dynamic macro

- 原因:内联 page.evaluate(直接操纵 ST 上下文),按源码手工移植
- run1 输入:`null`
- run1 输出:`a-b-c`
- run1 断言:toBe(actual=a-b-c, expected=a-b-c) ✓
- run2 输入:`null`
- run2 输出:`a-b-c`
- run2 断言:toBe(actual=a-b-c, expected=a-b-c) ✓

### [engine] MacroEngine > Dynamic macros > MacroDefinitionOptions dynamic macros > should respect strictArgs: false in dynamic macro with options

- 原因:内联 page.evaluate(直接操纵 ST 上下文),按源码手工移植
- run1 输入:`null`
- run1 输出:`#abc#`
- run1 断言:toBe(actual=#abc#, expected=#abc#) ✓;toBeTruthy(actual=true, expected=undefined) ✓
- run2 输入:`null`
- run2 输出:`#abc#`
- run2 断言:toBe(actual=#abc#, expected=#abc#) ✓;toBeTruthy(actual=true, expected=undefined) ✓

### [engine] MacroEngine > Dynamic macros > Dynamic macro priority and case sensitivity > should override registered macro with dynamic macro of same name

- 原因:内联 page.evaluate(直接操纵 ST 上下文),按源码手工移植
- run1 输入:`null`
- run1 输出:`DynamicUser`
- run1 断言:toBe(actual=DynamicUser, expected=DynamicUser) ✓
- run2 输入:`null`
- run2 输出:`DynamicUser`
- run2 断言:toBe(actual=DynamicUser, expected=DynamicUser) ✓

### [engine] MacroEngine > Dynamic macros > Dynamic macro priority and case sensitivity > should match dynamic macro names case-insensitively

- 原因:内联 page.evaluate(直接操纵 ST 上下文),按源码手工移植
- run1 输入:`null`
- run1 输出:`{"r1":"value","r2":"value","r3":"value"}`
- run1 断言:toBe(actual=value, expected=value) ✓;toBe(actual=value, expected=value) ✓;toBe(actual=value, expected=value) ✓
- run2 输入:`null`
- run2 输出:`{"r1":"value","r2":"value","r3":"value"}`
- run2 断言:toBe(actual=value, expected=value) ✓;toBe(actual=value, expected=value) ✓;toBe(actual=value, expected=value) ✓

### [engine] MacroEngine > Dynamic macros > Dynamic macro priority and case sensitivity > should resolve multiple different dynamic macros in same evaluation

- 原因:内联 page.evaluate(直接操纵 ST 上下文),按源码手工移植
- run1 输入:`null`
- run1 输出:`alpha-beta-gamma`
- run1 断言:toBe(actual=alpha-beta-gamma, expected=alpha-beta-gamma) ✓
- run2 输入:`null`
- run2 输出:`alpha-beta-gamma`
- run2 断言:toBe(actual=alpha-beta-gamma, expected=alpha-beta-gamma) ✓

### [engine] MacroEngine > Macro flags > should pass flags to macro handler

- 原因:内联 page.evaluate(直接操纵 ST 上下文),按源码手工移植
- run1 输入:`null`
- run1 输出:`[none] / [!] / [!,?]`
- run1 断言:toBe(actual=[none] / [!] / [!,?], expected=[none] / [!] / [!,?]) ✓
- run2 输入:`null`
- run2 输出:`[none] / [!] / [!,?]`
- run2 断言:toBe(actual=[none] / [!] / [!,?], expected=[none] / [!] / [!,?]) ✓

### [engine] MacroEngine > Macro flags > should correctly identify individual flags in handler

- 原因:内联 page.evaluate(直接操纵 ST 上下文),按源码手工移植
- run1 输入:`null`
- run1 输出:`noflags | immediate | delayed | filter | preserveWhitespace | immediate+delayed+filter`
- run1 断言:toBe(actual=noflags | immediate | delayed | filter | preserveWhitespace | immediate+delayed+filter, expected=noflags | immediate | delayed | filter | preserveWhitespace | immediate+delayed+filter) ✓
- run2 输入:`null`
- run2 输出:`noflags | immediate | delayed | filter | preserveWhitespace | immediate+delayed+filter`
- run2 断言:toBe(actual=noflags | immediate | delayed | filter | preserveWhitespace | immediate+delayed+filter, expected=noflags | immediate | delayed | filter | preserveWhitespace | immediate+delayed+filter) ✓

### [engine] MacroEngine > Macro flags > should handle multiple flags with whitespace

- 原因:内联 page.evaluate(直接操纵 ST 上下文),按源码手工移植
- run1 输入:`null`
- run1 输出:`3`
- run1 断言:toBe(actual=3, expected=3) ✓
- run2 输入:`null`
- run2 输出:`3`
- run2 断言:toBe(actual=3, expected=3) ✓

### [engine] MacroEngine > Scoped macros > should be equivalent to inline argument syntax

- 原因:2 次 evaluate — 有状态多步序列,手工移植
- run1 输入:`{{setvar::myvar::test value}}{{getvar::myvar}}` , `{{setvar::myvar}}test value{{/setvar}}{{getvar::myvar}}`
- run1 输出:`test value` , `test value`
- run1 断言:toBe(actual=test value, expected=test value) ✓
- run2 输入:`{{setvar::myvar::test value}}{{getvar::myvar}}` , `{{setvar::myvar}}test value{{/setvar}}{{getvar::myvar}}`
- run2 输出:`test value` , `test value`
- run2 断言:toBe(actual=test value, expected=test value) ✓

### [engine] MacroEngine > Scoped macros > should set isScoped to true for scoped macro invocation

- 原因:内联 page.evaluate(直接操纵 ST 上下文),按源码手工移植
- run1 输入:`null`
- run1 输出:`isScoped:true`
- run1 断言:toBe(actual=isScoped:true, expected=isScoped:true) ✓
- run2 输入:`null`
- run2 输出:`isScoped:true`
- run2 断言:toBe(actual=isScoped:true, expected=isScoped:true) ✓

### [engine] MacroEngine > Scoped macros > should set isScoped to false for inline argument syntax

- 原因:内联 page.evaluate(直接操纵 ST 上下文),按源码手工移植
- run1 输入:`null`
- run1 输出:`isScoped:false`
- run1 断言:toBe(actual=isScoped:false, expected=isScoped:false) ✓
- run2 输入:`null`
- run2 输出:`isScoped:false`
- run2 断言:toBe(actual=isScoped:false, expected=isScoped:false) ✓

### [engine] MacroEngine > Scoped macros > should keep scoped macro raw when argument count is below minimum

- 原因:内联 page.evaluate(直接操纵 ST 上下文),按源码手工移植
- run1 输入:`null`
- run1 输出:`{{test-3args::first}}second{{/test-3args}}`
- run1 断言:toBe(actual={{test-3args::first}}second{{/test-3args}}, expected={{test-3args::first}}second{{/test-3args}}) ✓
- run2 输入:`null`
- run2 输出:`{{test-3args::first}}second{{/test-3args}}`
- run2 断言:toBe(actual={{test-3args::first}}second{{/test-3args}}, expected={{test-3args::first}}second{{/test-3args}}) ✓

### [engine] MacroEngine > Scoped macros > should evaluate inner macros before outer macro in scoped content

- 原因:内联 page.evaluate(直接操纵 ST 上下文),按源码手工移植
- run1 输入:`null`
- run1 输出:`{"result":"[outer:before INNER after]","order":"inner,outer"}`
- run1 断言:toBe(actual=[outer:before INNER after], expected=[outer:before INNER after]) ✓;toBe(actual=inner,outer, expected=inner,outer) ✓
- run2 输入:`null`
- run2 输出:`{"result":"[outer:before INNER after]","order":"inner,outer"}`
- run2 断言:toBe(actual=[outer:before INNER after], expected=[outer:before INNER after]) ✓;toBe(actual=inner,outer, expected=inner,outer) ✓

### [engine] MacroEngine > Pre/Post Processor Registration > should run custom pre-processor before macro evaluation

- 原因:内联 page.evaluate(直接操纵 ST 上下文),按源码手工移植
- run1 输入:`null`
- run1 输出:`Hello TestUser!`
- run1 断言:toBe(actual=Hello TestUser!, expected=Hello TestUser!) ✓
- run2 输入:`null`
- run2 输出:`Hello TestUser!`
- run2 断言:toBe(actual=Hello TestUser!, expected=Hello TestUser!) ✓

### [engine] MacroEngine > Pre/Post Processor Registration > should run custom post-processor after macro evaluation

- 原因:内联 page.evaluate(直接操纵 ST 上下文),按源码手工移植
- run1 输入:`null`
- run1 输出:`[Hello TestUser!]`
- run1 断言:toBe(actual=[Hello TestUser!], expected=[Hello TestUser!]) ✓
- run2 输入:`null`
- run2 输出:`[Hello TestUser!]`
- run2 断言:toBe(actual=[Hello TestUser!], expected=[Hello TestUser!]) ✓

### [engine] MacroEngine > Pre/Post Processor Registration > should execute pre-processors in priority order (lower first)

- 原因:内联 page.evaluate(直接操纵 ST 上下文),按源码手工移植
- run1 输入:`null`
- run1 输出:`XAB`
- run1 断言:toBe(actual=XAB, expected=XAB) ✓
- run2 输入:`null`
- run2 输出:`XAB`
- run2 断言:toBe(actual=XAB, expected=XAB) ✓

### [engine] MacroEngine > Pre/Post Processor Registration > should execute post-processors in priority order (lower first)

- 原因:内联 page.evaluate(直接操纵 ST 上下文),按源码手工移植
- run1 输入:`null`
- run1 输出:`([X])`
- run1 断言:toBe(actual=([X]), expected=([X])) ✓
- run2 输入:`null`
- run2 输出:`([X])`
- run2 断言:toBe(actual=([X]), expected=([X])) ✓

### [engine] MacroEngine > Pre/Post Processor Registration > should successfully remove a registered pre-processor

- 原因:内联 page.evaluate(直接操纵 ST 上下文),按源码手工移植
- run1 输入:`null`
- run1 输出:`{"result":"Test","removed":true}`
- run1 断言:toBe(actual=true, expected=true) ✓;toBe(actual=Test, expected=Test) ✓
- run2 输入:`null`
- run2 输出:`{"result":"Test","removed":true}`
- run2 断言:toBe(actual=true, expected=true) ✓;toBe(actual=Test, expected=Test) ✓

### [engine] MacroEngine > Pre/Post Processor Registration > should return false when removing non-existent processor

- 原因:内联 page.evaluate(直接操纵 ST 上下文),按源码手工移植
- run1 输入:`null`
- run1 输出:`false`
- run1 断言:toBe(actual=false, expected=false) ✓
- run2 输入:`null`
- run2 输出:`false`
- run2 断言:toBe(actual=false, expected=false) ✓

### [engine] MacroEngine > Pre/Post Processor Registration > should pass env to pre-processor handlers

- 原因:内联 page.evaluate(直接操纵 ST 上下文),按源码手工移植
- run1 输入:`null`
- run1 输出:`Hello EnvUser!`
- run1 断言:toBe(actual=Hello EnvUser!, expected=Hello EnvUser!) ✓
- run2 输入:`null`
- run2 输出:`Hello EnvUser!`
- run2 断言:toBe(actual=Hello EnvUser!, expected=Hello EnvUser!) ✓

### [engine] MacroEngine > Pre/Post Processor Registration > should pass env to post-processor handlers

- 原因:内联 page.evaluate(直接操纵 ST 上下文),按源码手工移植
- run1 输入:`null`
- run1 输出:`Message (by EnvChar)`
- run1 断言:toBe(actual=Message (by EnvChar), expected=Message (by EnvChar)) ✓
- run2 输入:`null`
- run2 输出:`Message (by EnvChar)`
- run2 断言:toBe(actual=Message (by EnvChar), expected=Message (by EnvChar)) ✓

## nondeterministic(7)

> 移植要点:随机/时间依赖 — Kotlin 侧改为性质断言(取值范围/结构),见方案 §7 seedrandom 风险条

### [engine] MacroEngine > Delayed Argument Resolution ({{if}} branch isolation) > should NOT execute setvar in false branch

- 原因:run1 ≠ run2(时间/随机依赖)
- run1 输入:`dt_1789398499367_k00odtw11ec`
- run1 输出:``
- run1 断言:toBe(actual=, expected=) ✓
- run2 输入:`dt_1789398501874_vbi33crehu`
- run2 输出:``
- run2 断言:toBe(actual=, expected=) ✓

### [engine] MacroEngine > Delayed Argument Resolution ({{if}} branch isolation) > should execute setvar in true branch

- 原因:run1 ≠ run2(时间/随机依赖)
- run1 输入:`dt_1789398503229_1xpqk2l0vn3`
- run1 输出:`was-set`
- run1 断言:toBe(actual=was-set, expected=was-set) ✓
- run2 输入:`dt_1789398505730_ke5e6k53m3p`
- run2 输出:`was-set`
- run2 断言:toBe(actual=was-set, expected=was-set) ✓

### [engine] MacroEngine > Delayed Argument Resolution ({{if}} branch isolation) > should only execute setvar in chosen else branch

- 原因:run1 ≠ run2(时间/随机依赖)
- run1 输入:`dt_1789398504397_0v7ad6vnpcv`
- run1 输出:`else-branch`
- run1 断言:toBe(actual=else-branch, expected=else-branch) ✓
- run2 输入:`dt_1789398506927_v4bjoux7gy`
- run2 输出:`else-branch`
- run2 断言:toBe(actual=else-branch, expected=else-branch) ✓

### [engine] MacroEngine > Delayed Argument Resolution ({{if}} branch isolation) > should only execute setvar in chosen then branch

- 原因:run1 ≠ run2(时间/随机依赖)
- run1 输入:`dt_1789398504398_bg5hs67sl0f`
- run1 输出:`then-branch`
- run1 断言:toBe(actual=then-branch, expected=then-branch) ✓
- run2 输入:`dt_1789398506919_w1pooz3q29c`
- run2 输出:`then-branch`
- run2 断言:toBe(actual=then-branch, expected=then-branch) ✓

### [engine] MacroEngine > Delayed Argument Resolution ({{if}} branch isolation) > should execute multiple setvars only in chosen branch

- 原因:run1 ≠ run2(时间/随机依赖)
- run1 输入:`dt_1789398508259_461yyivbw61`
- run1 输出:`a=right,b=right`
- run1 断言:toBe(actual=a=right,b=right, expected=a=right,b=right) ✓
- run2 输入:`dt_1789398510712_elpzkwv245`
- run2 输出:`a=right,b=right`
- run2 断言:toBe(actual=a=right,b=right, expected=a=right,b=right) ✓

### [engine] MacroEngine > Delayed Argument Resolution ({{if}} branch isolation) > should handle nested if with delayed resolution

- 原因:run1 ≠ run2(时间/随机依赖)
- run1 输入:`dt_nested_1789398509406_5zs5318e9s`
- run1 输出:`outer=yes,inner=correct`
- run1 断言:toBe(actual=outer=yes,inner=correct, expected=outer=yes,inner=correct) ✓
- run2 输入:`dt_nested_1789398511901_wpjoin2cj6`
- run2 输出:`outer=yes,inner=correct`
- run2 断言:toBe(actual=outer=yes,inner=correct, expected=outer=yes,inner=correct) ✓

### [engine] MacroEngine > Delayed Argument Resolution ({{if}} branch isolation) > should work with variable shorthand condition and delayed resolution

- 原因:run1 ≠ run2(时间/随机依赖)
- run1 输入:`dt_varsh_1789398509407_znybnjszai`
- run1 输出:`falsy`
- run1 断言:toBe(actual=falsy, expected=falsy) ✓
- run2 输入:`dt_varsh_1789398511902_cpw420qxzq5`
- run2 输出:`falsy`
- run2 断言:toBe(actual=falsy, expected=falsy) ✓


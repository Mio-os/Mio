package com.mine.minechat.core.highlight

/**
 * 各语法回归基线共用的样例句（golden 与 API 用例都从这里取，避免两处漂移）。
 *
 * 每段都刻意覆盖该语法的核心分词路径：关键字 / 字符串（含插值）/ 数字 / 注释 / 类型或属性；
 * XML 另覆盖属性值与实体。改动这些样例句等于改动 golden 基线，须同步复核预期。
 */
internal object Samples {

    val PYTHON = """
        import os

        def greet(name: str) -> str:
            msg = f"Hello, {name}!"
            if len(name) > 0:
                return msg  # greet
            return None
    """.trimIndent()

    val XML = """
        <div class="box">Hi &amp; bye</div>
        <!-- note -->
    """.trimIndent()

    val JSON = """{"name": "mine", "count": 42, "ok": true}"""

    val KOTLIN = """
        class Greeter(val name: String) {
            fun greet(): String = "Hi, ${'$'}name!"
        }
    """.trimIndent()

    val JAVASCRIPT = """
        const greet = (name) => {
          const msg = `Hi, ${'$'}{name}!`;
          return msg.length > 0;
        };
    """.trimIndent()

    /** 语言名 → 样例句。键必须与 [com.mine.minechat.core.highlight.languages.builtinLanguages] 注册的别名一致。 */
    val ALL: List<Pair<String, String>> = listOf(
        "python" to PYTHON,
        "xml" to XML,
        "json" to JSON,
        "kotlin" to KOTLIN,
        "javascript" to JAVASCRIPT,
    )
}
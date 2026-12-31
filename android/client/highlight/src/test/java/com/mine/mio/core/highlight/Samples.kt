package com.mine.mio.core.highlight

// 各语法回归基线共用的样例句（golden 与 API 用例共用）；改动前五门样例句 = 改动 golden 基线，须同步复核预期。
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

    val MARKDOWN = """
        # Title
        > quote line
        - **bold** and *italic* with `code` and [link](https://example.com)
        ```
        body
        ```
    """.trimIndent()

    val BASH = """
        #!/usr/bin/env bash
        # comment
        NAME="Mio"
        if [ -n "${'$'}NAME" ]; then
          echo --flag "Hi ${'$'}{NAME}" && exit 0
        fi
    """.trimIndent()

    val TYPESCRIPT = """
        interface User { readonly id: number; name: string; }
        const load = async (id: number): Promise<User> => fetch(`/u/${'$'}{id}`);
    """.trimIndent()

    val JAVA = """
        @Deprecated
        public class Greeter {
            public String greet(int n) { return "hi" + n; }
        }
    """.trimIndent()

    val CPP = """
        #include <vector>
        struct Point { int x; };
        int sum(int a, int b) { return a + b; } // ok
    """.trimIndent()

    val GO = """
        package main
        type User struct { Name string }
        func main() { n := len("hi"); println(n) }
    """.trimIndent()

    val RUST = """
        #[derive(Debug)]
        struct User<'a> { name: &'a str }
        fn main() { println!("hi {}", 42u32); }
    """.trimIndent()

    val SQL = """
        -- query
        SELECT COUNT(*) AS total FROM `users` WHERE age >= 18 AND name = 'Mio';
    """.trimIndent()

    val YAML = """
        ---
        # config
        name: mio
        enabled: true
        ports:
          - 8080
    """.trimIndent()

    val CSS = """
        @media screen {
          .card:hover { color: #ff00aa; padding: 12px !important; }
        }
    """.trimIndent()

    // 语言名 → 样例句；键须与 Languages.kt 注册表一致。
    val ALL: List<Pair<String, String>> = listOf(
        "python" to PYTHON,
        "xml" to XML,
        "json" to JSON,
        "kotlin" to KOTLIN,
        "javascript" to JAVASCRIPT,
        "markdown" to MARKDOWN,
        "bash" to BASH,
        "typescript" to TYPESCRIPT,
        "java" to JAVA,
        "cpp" to CPP,
        "go" to GO,
        "rust" to RUST,
        "sql" to SQL,
        "yaml" to YAML,
        "css" to CSS,
    )
}

package com.mine.mio.core.highlight.languages

import com.mine.mio.core.highlight.core.Syntax
import com.mine.mio.core.highlight.core.syntax

// SQL 词法：块/行注释 → 单引号串 → 反引号/双引号标识符 → 大小写不敏感关键字 → 聚合/常用函数 → 数据类型 → 数字 → 操作符。
internal val SQL: Syntax = syntax("sql", setOf("sqlite", "postgres", "postgresql", "mysql")) {
    multilineRule("block-comment", """/\*[\s\S]*?\*/""", """/\*""", """\*/""", "comment")
    rule("""--[^\n]*""", "comment")
    rule("""'(?:[^']|'')*'""", "string")
    rule("""`[^`\n]*`|"(?:[^"\\\n]|\\.)*"""", "attr")
    rule("""(?i)\b(?:true|false|null)\b""", "literal")
    rule(
        """(?i)\b(?:add|all|alter|and|as|asc|between|by|case|check|column|commit|constraint|create|cross|database|default|delete|desc|distinct|drop|else|end|except|exists|explain|foreign|from|full|group|having|if|ilike|in|index|inner|insert|intersect|into|is|join|key|left|like|limit|not|offset|on|or|order|outer|over|partition|pragma|primary|references|returning|right|rollback|select|set|table|temp|temporary|then|transaction|trigger|union|unique|update|using|values|view|when|where|with)\b""",
        "keyword",
    )
    rule(
        """(?i)\b(?:avg|cast|coalesce|concat|count|current_date|current_time|current_timestamp|dense_rank|first_value|group_concat|ifnull|json_extract|lag|last_value|lead|length|lower|ltrim|max|min|now|nullif|rank|replace|round|row_number|rtrim|substr|substring|sum|trim|upper)\b""",
        "built_in",
    )
    rule(
        """(?i)\b(?:bigint|binary|blob|bool|boolean|char|date|datetime|decimal|double|float|int|integer|json|jsonb|numeric|real|smallint|text|time|timestamp|uuid|varbinary|varchar)\b""",
        "type",
    )
    rule("""\b\d+(?:\.\d+)?\b""", "number")
    rule("""(?:<>|!=|<=|>=|\|\||::|->|->>)""", "operator")
}

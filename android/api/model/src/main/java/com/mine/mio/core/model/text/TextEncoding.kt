package com.mine.mio.core.model.text

// 文本编码：与"文件格式"是两件不同的事——格式决定怎么染色，编码决定字节怎么翻译成字符。
// 把两者混为一谈（直接 UTF-8 硬读）会把 GBK 文件读成乱码、一保存就永久毁文件。
// 住 api:model（纯 Kotlin 零依赖）：platform:container 读写文件与 client:editor 都要用，
// 不能让容器模块依赖带 Compose 的编辑器模块。
//
// ⚠ 「带 BOM」与「无 BOM」必须是**两个档位**，不能合用一个：
// 无 BOM 的 UTF-16 若按带 BOM 档解码，会白跳 2 字节 = 吃掉两个真实字符；
// 保存时还会凭空写进一个原本不存在的 BOM。两者都是静默毁文件。
enum class TextEncoding(val displayName: String) {
    Utf8("UTF-8"),
    Utf8Bom("UTF-8 BOM"),
    Utf16Le("UTF-16 LE"),
    Utf16Be("UTF-16 BE"),

    // 无 BOM 的 UTF-16（靠 NUL 奇偶分布嗅出来）：解码不跳字节、编码不回写 BOM。
    // LE/BE 必须分开：拿 LE 解 BE 数据得到的是另一套字符（中文全乱），不是「差不多的结果」。
    Utf16LeNoBom("UTF-16 LE (无 BOM)"),
    Utf16BeNoBom("UTF-16 BE (无 BOM)"),

    Gb18030("GB18030"),

    // 兜底：非 UTF-8 且判不出具体编码时按 Latin-1（单字节全映射，绝不丢字节）
    Latin1("Latin-1"),
    ;

    // 是否带 BOM（BOM 保存时要原样写回）
    val hasBom: Boolean
        get() = this == Utf8Bom || this == Utf16Le || this == Utf16Be

    // 解码时需要跳过几个字节（严格等于文件里真实存在的 BOM 长度）
    val bomSkip: Int
        get() = when (this) {
            Utf8Bom -> 3
            Utf16Le, Utf16Be -> 2
            else -> 0
        }

    companion object {
        // 存盘时用的编码名（如 ContainerFileText.encoding）→ 枚举；同时兼容 displayName 与枚举名，认不出回落 UTF-8
        fun fromName(name: String): TextEncoding =
            entries.firstOrNull {
                it.displayName.equals(name, ignoreCase = true) || it.name.equals(name, ignoreCase = true)
            } ?: Utf8
    }
}

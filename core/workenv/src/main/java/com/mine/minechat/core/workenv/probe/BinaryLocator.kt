package com.mine.minechat.core.workenv.probe

import java.io.File

// 伪装二进制定位器：随包 .so 解压进 nativeLibraryDir（app 唯一可执行落点），
// 命名契约 lib<tool>.so ↔ 工具名 <tool>；定位判定 = 是文件 + canExecute，真能不能跑归探针。
class BinaryLocator(val nativeLibraryDir: File) {

    // 按工具名定位可执行文件；不在场/不可执行 = null
    fun locate(tool: String): File? {
        val file = File(nativeLibraryDir, "lib$tool.so")
        return if (file.isFile && file.canExecute()) file else null
    }

    val ripgrep: File? get() = locate("rg")
    val busybox: File? get() = locate("busybox")
    val jq: File? get() = locate("jq")

    // 系统自带 toybox（Android 6+ 恒在场，作 busybox 缺位时的兜底参照）
    val toybox: File? get() = TOYBOX.takeIf { it.isFile && it.canExecute() }

    private companion object {
        val TOYBOX = File("/system/bin/toybox")
    }
}

package com.mine.mio.core.container.probe

import com.mine.mio.core.container.env.HostBinaryLocator
import java.io.File

// 伪装二进制定位器（Android nativeLibraryDir 形态）：随包 .so 解压进 nativeLibraryDir，
// 命名契约 lib<tool>.so ↔ 工具名 <tool>；定位判定 = 是文件 + canExecute，真能不能跑归探针。
class BinaryLocator(val nativeLibraryDir: File) : HostBinaryLocator {

    // 按工具名定位可执行文件；不在场/不可执行 = null
    override fun locate(tool: String): File? {
        val file = File(nativeLibraryDir, "lib$tool.so")
        return if (file.isFile && file.canExecute()) file else null
    }

    override val ripgrep: File? get() = locate("rg")

    // 系统自带 toybox（Android 6+ 恒在场）
    override val toybox: File? get() = TOYBOX.takeIf { it.isFile && it.canExecute() }

    private companion object {
        val TOYBOX = File("/system/bin/toybox")
    }
}

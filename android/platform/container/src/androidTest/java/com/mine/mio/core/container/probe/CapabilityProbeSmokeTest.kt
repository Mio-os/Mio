package com.mine.mio.core.container.probe

import android.os.Build
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.mine.mio.core.container.filecore.ContainerLimits
import com.mine.mio.core.container.runtime.ProotCommand
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.util.concurrent.TimeUnit

// app-uid 真 exec 冒烟：在插桩进程（app uid、untrusted_app 域、zygote seccomp）内跑探针全形态
// + proot 追踪双闸门；非 arm64 设备环境性跳过。
@RunWith(AndroidJUnit4::class)
class CapabilityProbeSmokeTest {

    private val ctx get() = InstrumentationRegistry.getInstrumentation().targetContext

    @Test
    fun 探针_app_uid_全形态真exec() {
        assumeTrue("仅 arm64 设备跑", Build.SUPPORTED_ABIS.contains("arm64-v8a"))
        val libDir = File(ctx.applicationInfo.nativeLibraryDir)
        println("DIAG nativeLibraryDir=${libDir.absolutePath}")
        libDir.listFiles()?.forEach {
            println("DIAG lib: ${it.name} ${it.length()}B canExec=${it.canExecute()}")
        }

        // 裸 exec 明细打印（诊断用）
        rawExec("rg", listOf(File(libDir, "librg.so").absolutePath, "--version"))
        rawExec(
            "proot",
            listOf(File(libDir, "libproot_exec.so").absolutePath, "--version"),
            mapOf("PROOT_LOADER" to File(libDir, "libproot_loader.so").absolutePath),
        )

        val cap = CapabilityProbe(BinaryLocator(libDir)).get()
        println("DIAG probe: rg=${cap.ripgrep} toybox=${cap.toybox} proot=${cap.proot}")
        println("DIAG detail: ${cap.detail}")
        assertTrue("rg 应 app-uid 可 exec：${cap.detail}", cap.ripgrep)
        assertTrue("proot 应 app-uid 可 exec：${cap.detail}", cap.proot)
    }

    // app-uid proot 追踪闸门：裸 ptrace 能跑（M2 shell 物理前提）。
    @Test
    fun proot追踪闸门_ptrace() {
        assumeTrue("仅 arm64 设备跑", Build.SUPPORTED_ABIS.contains("arm64-v8a"))
        val libDir = File(ctx.applicationInfo.nativeLibraryDir)
        val tmpDir = File(ctx.filesDir, "container-runtime/tmp").apply { mkdirs() }
        val env = ProotCommand.env(File(libDir, "libproot_loader.so"), tmpDir)
        val proot = File(libDir, "libproot_exec.so").absolutePath

        val gate = execCapture(listOf(proot, "/system/bin/true"), env)
        assertEquals("proot ptrace 闸门应 app-uid 通过（M2 shell 物理前提）", 0, gate.exit)
    }

    // exec 结果快照：exit=null 即超时强杀
    private data class ExecOutcome(val exit: Int?, val lines: List<String>)

    // 读尽输出后收 exit；诊断/断言两用
    private fun execCapture(cmd: List<String>, env: Map<String, String> = emptyMap()): ExecOutcome {
        val process = ProcessBuilder(cmd).redirectErrorStream(true)
            .apply { environment().putAll(env) }
            .start()
        val lines = process.inputStream.bufferedReader().readLines()
        val finished = process.waitFor(ContainerLimits.PROBE_TIMEOUT_MS, TimeUnit.MILLISECONDS)
        if (!finished) {
            process.destroyForcibly()
            return ExecOutcome(null, lines)
        }
        return ExecOutcome(process.exitValue(), lines)
    }

    // 单枚裸 exec：不打断言，全量打印（诊断存档用）
    private fun rawExec(tag: String, cmd: List<String>, env: Map<String, String> = emptyMap()) {
        val started = System.currentTimeMillis()
        val outcome = try {
            execCapture(cmd, env)
        } catch (e: Exception) {
            println("DIAG $tag: EXCEPTION ${e.javaClass.simpleName}: ${e.message}")
            return
        }
        val ms = System.currentTimeMillis() - started
        if (outcome.exit == null) {
            println("DIAG $tag: TIMEOUT >${ContainerLimits.PROBE_TIMEOUT_MS}ms")
            return
        }
        println("DIAG $tag: exit=${outcome.exit} ${ms}ms out=${outcome.lines.take(2)}")
    }
}

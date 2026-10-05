package com.mine.minechat.core.workenv.probe

import android.os.Build
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.mine.minechat.core.workenv.filecore.WorkEnvLimits
import com.mine.minechat.core.workenv.linuxenv.ProotCommand
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.util.concurrent.TimeUnit

/**
 * app-uid 真 exec 冒烟（2026-10-05 用户报「能力档案 jq 缺席」诊断落点 → 常驻回归门）：
 * NOTICE ①b 的二级验证 = adb shell uid exec——shell 域与 app 的 SELinux/seccomp 语境不同，
 * 「adb 绿」≠「应用内绿」。本测试在插桩进程（app uid、untrusted_app 域、zygote seccomp）内
 * 跑 [CapabilityProbe] 全形态 + proot 追踪双闸门——探针吞掉的失败细节在此现形。
 * arm64 门：ABI 收敛后随包只有 arm64 二进制，非 arm64 设备环境性跳过。
 */
@RunWith(AndroidJUnit4::class)
class CapabilityProbeSmokeTest {

    private val ctx get() = InstrumentationRegistry.getInstrumentation().targetContext

    @Test
    fun 探针四枚_app_uid_全形态真exec() {
        assumeTrue("仅 arm64 设备跑", Build.SUPPORTED_ABIS.contains("arm64-v8a"))
        val libDir = File(ctx.applicationInfo.nativeLibraryDir)
        println("DIAG nativeLibraryDir=${libDir.absolutePath}")
        libDir.listFiles()?.forEach {
            println("DIAG lib: ${it.name} ${it.length()}B canExec=${it.canExecute()}")
        }

        // 裸 exec 明细（探针 execFirstLine 吞细节，这里 exit/耗时/输出全打印）。
        // jq 裸 exec 预期 exit=159（SIGSYS：glibc 启动二 syscall 被 zygote seccomp 杀，
        // 见 CapabilityProbe.execJq KDoc）——此行仅留语境存档，判定归下方探针断言（经 proot）。
        rawExec("rg", listOf(File(libDir, "librg.so").absolutePath, "--version"))
        rawExec("jq-raw", listOf(File(libDir, "libjq.so").absolutePath, "--version"))
        rawExec(
            "proot",
            listOf(File(libDir, "libproot_exec.so").absolutePath, "--version"),
            mapOf("PROOT_LOADER" to File(libDir, "libproot_loader.so").absolutePath),
        )

        // 探针全形态（busybox 走符号链接农场、jq 走 proot 追踪，与真 app 同路径）
        val cap = CapabilityProbe(
            BinaryLocator(libDir),
            busyboxLinkDir = File(ctx.filesDir, "workenv/bin"),
            prootTmpDir = File(ctx.filesDir, "workenv/tmp"),
        ).get()
        println("DIAG probe: rg=${cap.ripgrep} busybox=${cap.busybox} jq=${cap.jq} " +
            "toybox=${cap.toybox} proot=${cap.proot}")
        println("DIAG detail: ${cap.detail}")
        assertTrue("rg 应 app-uid 可 exec：${cap.detail}", cap.ripgrep)
        assertTrue("busybox 应 app-uid 可 exec：${cap.detail}", cap.busybox)
        assertTrue("jq 应消费语境（proot 追踪）可用：${cap.detail}", cap.jq)
        assertTrue("proot 应 app-uid 可 exec：${cap.detail}", cap.proot)
    }

    /**
     * app-uid proot 追踪双闸门（2026-10-05 诊断定形转常驻）：
     * ① **裸 ptrace 硬闸门**——T13 当年只在 adb shell 域验过；此为 M2 shell 物理前提
     *   （proot ptrace 在 zygote seccomp 语境下能跑）的应用内实证；
     * ② **jq 消费语境可用**——官方 jq arm64 = glibc 静态件，app-uid 裸 exec 必被 SIGSYS 杀
     *   （set_robust_list/rseq 不在 zygote 白名单）；proot 拦截 SIGSYS 仿真 -ENOSYS ⇒
     *   容器内满血（探针 jq 腿因此经 proot，[CapabilityProbe.execJq]）。
     * env 三件套走生产同款 [ProotCommand.env]。
     */
    @Test
    fun proot追踪双闸门_ptrace与jq消费语境() {
        assumeTrue("仅 arm64 设备跑", Build.SUPPORTED_ABIS.contains("arm64-v8a"))
        val libDir = File(ctx.applicationInfo.nativeLibraryDir)
        val tmpDir = File(ctx.filesDir, "workenv/tmp").apply { mkdirs() }
        val env = ProotCommand.env(File(libDir, "libproot_loader.so"), tmpDir)
        val proot = File(libDir, "libproot_exec.so").absolutePath

        val gate = execCapture(listOf(proot, "/system/bin/true"), env)
        assertEquals("proot ptrace 闸门应 app-uid 通过（M2 shell 物理前提）", 0, gate.exit)

        val jq = execCapture(listOf(proot, File(libDir, "libjq.so").absolutePath, "--version"), env)
        assertEquals("jq 应消费语境（proot 追踪）可用", 0, jq.exit)
        assertTrue("jq 版本横幅应现形：${jq.lines}", jq.lines.any { it.contains("jq-") })
    }

    /** exec 结果快照：exit=null 即超时强杀。 */
    private data class ExecOutcome(val exit: Int?, val lines: List<String>)

    /** 读尽输出（EOF 即进程已终）后收 exit；诊断/断言两用，不吞异常之外的细节。 */
    private fun execCapture(cmd: List<String>, env: Map<String, String> = emptyMap()): ExecOutcome {
        val process = ProcessBuilder(cmd).redirectErrorStream(true)
            .apply { environment().putAll(env) }
            .start()
        val lines = process.inputStream.bufferedReader().readLines()
        val finished = process.waitFor(WorkEnvLimits.PROBE_TIMEOUT_MS, TimeUnit.MILLISECONDS)
        if (!finished) {
            process.destroyForcibly()
            return ExecOutcome(null, lines)
        }
        return ExecOutcome(process.exitValue(), lines)
    }

    /** 单枚裸 exec：不吞异常不打断言，全量打印（诊断存档用，失败判定归探针断言）。 */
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
            println("DIAG $tag: TIMEOUT >${WorkEnvLimits.PROBE_TIMEOUT_MS}ms")
            return
        }
        println("DIAG $tag: exit=${outcome.exit} ${ms}ms out=${outcome.lines.take(2)}")
    }
}

package com.mine.mio.core.workenv.android

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.mine.mio.core.model.AndroidPrivilegeTier
import com.mine.mio.core.workenv.env.ShellBackendRouter
import com.mine.mio.core.workenv.env.ShellExecRequest
import com.mine.mio.core.workenv.env.ShellTarget
import com.mine.mio.core.workenv.linuxenv.WorkEnvShellException
import com.mine.mio.core.workenv.process.ProcessLauncher
import com.mine.mio.core.workenv.process.ProcessSessionManager
import com.mine.mio.core.workenv.process.ProcessStartOutcome
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

// M1 真机逻辑冒烟（不碰 UI）：验证 Root 探测、三层档位门控、uid=0 执行、严格 cwd、防变砖护栏与后台托管停止。
@RunWith(AndroidJUnit4::class)
class AndroidPrivilegeShellSmokeTest {

    private val ctx get() = InstrumentationRegistry.getInstrumentation().targetContext

    @Test
    fun M1_Root探测_执行_cwd_防变砖与后台托管全链路() = runBlocking {
        val rootBackend = RootShellBackend()
        val probe = rootBackend.probe(forceRefresh = true)
        println("DIAG root probe: available=${probe.available} su=${probe.suPath} mm=${probe.useMountMaster} provider=${probe.provider} uid=${probe.uid}")
        assumeTrue("当前设备未授予 Root 权限，跳过真机 Root 冒烟", probe.available)
        assertEquals(0, probe.uid)

        val manager = AndroidPrivilegeManager(ctx, rootBackend)
        try {
            // 1. 默认 STANDARD 档：禁止 target=root
            manager.setConfiguredTier(AndroidPrivilegeTier.STANDARD)
            val engine = AndroidWorkEnvFactory.create(ctx, rootBackend = rootBackend, privilegeGateway = manager)
            val router: ShellBackendRouter = engine.shellRouter
            val baseReq = ShellExecRequest(
                envId = "",
                command = "id",
                cwd = "/data/local/tmp",
                cwdFile = null,
                timeoutMs = 5_000L,
                workspaceDir = engine.privateDefaultDir,
                externalDir = null,
                skillsDir = engine.skillsDir,
                target = ShellTarget.ROOT,
            )
            var blocked = false
            try {
                router.execute(baseReq)
            } catch (_: WorkEnvShellException) {
                blocked = true
            }
            assertTrue("STANDARD 档必须拦截 target=root", blocked)

            // 2. 开启 ROOT + 设全局默认轨为 ROOT：target=auto 自动落 uid=0 且 cwd 严格生效
            val status = manager.setConfiguredTier(AndroidPrivilegeTier.ROOT)
            assertEquals(AndroidPrivilegeTier.ROOT, status.effectiveTier)
            assertEquals(0, status.effectiveUid)
            manager.setDefaultShellTrack(AndroidPrivilegeTier.ROOT)

            val idRes = router.execute(baseReq.copy(target = ShellTarget.AUTO, command = "id"))
            println("DIAG root id: exit=${idRes.exit} mode=${idRes.mode} out=${idRes.output.trim()}")
            assertEquals(0, idRes.exit)
            assertTrue("输出应含 uid=0：${idRes.output}", idRes.output.contains("uid=0"))

            val pwdRes = router.execute(baseReq.copy(target = ShellTarget.ROOT, cwd = "/data/local/tmp", command = "pwd"))
            println("DIAG root pwd: exit=${pwdRes.exit} out=${pwdRes.output.trim()}")
            assertEquals(0, pwdRes.exit)
            assertTrue("cwd 应落 /data/local/tmp：${pwdRes.output}", pwdRes.output.trim().endsWith("/data/local/tmp"))

            // 3. 防变砖护栏生效
            var guardBlocked = false
            try {
                router.execute(baseReq.copy(target = ShellTarget.ROOT, command = "rm -rf /"))
            } catch (e: WorkEnvShellException) {
                guardBlocked = e.message.orEmpty().contains("防变砖")
            }
            assertTrue("防变砖护栏必须拦截 rm -rf /", guardBlocked)

            // 4. 后台进程托管：超短前台等待自动晋升后台，可正常停止并收口
            val jobsDir = File(ctx.cacheDir, "m1_root_smoke_jobs").apply { mkdirs() }
            val processes = ProcessSessionManager(jobsDir)
            val spec = router.prepareLaunch(baseReq.copy(target = ShellTarget.ROOT, command = "echo M1_BG_OK; sleep 20"))!!
            val outcome = processes.launch(
                envId = "",
                sessionId = "smoke",
                workspaceBindingId = "smoke",
                command = "echo M1_BG_OK; sleep 20",
                cwd = "/data/local/tmp",
                mode = spec.mode,
                runInBackground = false,
                isDaemon = false,
                waitMs = 1_000L,
                backgroundTimeoutMs = 60_000L,
            ) { logFile -> ProcessLauncher.start(spec, logFile) }
            assertTrue("长耗时 Root 命令应自动晋升后台", outcome is ProcessStartOutcome.Backgrounded)
            val snap = (outcome as ProcessStartOutcome.Backgrounded).snapshot
            val stopResult = processes.stop(snap.id)
            assertTrue("后台 Root 进程应可正常终止", stopResult != null)
            processes.shutdown()
        } finally {
            // 恢复默认 STANDARD 档，不污染测试机偏好
            manager.setConfiguredTier(AndroidPrivilegeTier.STANDARD)
        }
    }
}

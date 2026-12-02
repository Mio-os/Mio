package com.mine.mio.core.workenv.android

import android.content.Context
import android.os.Build
import android.system.Os
import com.mine.mio.core.domain.workenv.AdbShellExecutor
import com.mine.mio.core.model.WorkEnvKind
import com.mine.mio.core.workenv.WorkEnvEngine
import com.mine.mio.core.workenv.env.HostPrivilegeGateway
import com.mine.mio.core.workenv.env.HostStorageGateway
import com.mine.mio.core.workenv.env.PlatformWorkEnvProfile
import com.mine.mio.core.workenv.env.ShellBackend
import com.mine.mio.core.workenv.probe.BinaryLocator
import java.io.File

// Android 宿主机存储与全文件权限网关
class AndroidHostStorageGateway(
    private val context: Context,
) : HostStorageGateway {
    override fun isHostAccessGranted(): Boolean = ExternalStorageAccess.isGranted(context)
    override fun defaultSharedRoot(): File? = ExternalStorageAccess.sharedRoot()
    override fun deniedReason(): String = "全文件访问未获 Android 授权"
}

// Android 平台 WorkEnv 引擎装配工厂：接入 nativeLibraryDir 伪装 .so、proot 容器后端与 Os.symlink
object AndroidWorkEnvFactory {

    private const val BASE_DIR_NAME = "workenv"

    fun create(
        context: Context,
        adbExecutor: AdbShellExecutor? = null,
        rootBackend: RootShellBackend = RootShellBackend(),
        privilegeGateway: HostPrivilegeGateway? = null,
    ): WorkEnvEngine {
        val appContext = context.applicationContext
        val nativeLibDir = File(appContext.applicationInfo.nativeLibraryDir)
        val abi = Build.SUPPORTED_ABIS.firstOrNull() ?: "unknown"
        val storageGateway = AndroidHostStorageGateway(appContext)
        val adbBackend: ShellBackend? = adbExecutor?.let { AdbShellBackend(it) }
        val resolvedGateway = privilegeGateway ?: AndroidPrivilegeManager(appContext, rootBackend, adbExecutor)
        val fileBridge = AndroidPrivilegedFileBridge(resolvedGateway, rootBackend, adbExecutor)
        return WorkEnvEngine(
            baseDir = File(appContext.filesDir, BASE_DIR_NAME),
            nativeLibraryDir = nativeLibDir,
            abiProvider = { Build.SUPPORTED_ABIS.firstOrNull() ?: "unknown" },
            allFilesGranted = { storageGateway.isHostAccessGranted() },
            sharedRoot = { storageGateway.defaultSharedRoot() },
            skillsDir = File(appContext.filesDir, "skills"),
            jobsDir = File(appContext.filesDir, "jobs"),
            binaryLocator = BinaryLocator(nativeLibDir),
            storageGateway = storageGateway,
            adbShellBackendOverride = adbBackend,
            rootShellBackendOverride = rootBackend,
            privilegeGateway = resolvedGateway,
            privilegedFileBridge = fileBridge,
            preferContainerWhenAvailable = false,
            platformProfile = PlatformWorkEnvProfile(
                osName = "Android",
                abi = abi,
                defaultKind = WorkEnvKind.ANDROID_PROOT,
                supportsContainer = true,
                exposeSeparateNativeShell = false,
            ),
            symlinker = { target, link -> Os.symlink(target, link) },
            // 获全文件访问授权后默认工作目录直接落 /storage/emulated/0/Mio（受控 Linux 主世界）；未授权回退私有目录
            defaultWorkingDirProvider = {
                if (storageGateway.isHostAccessGranted()) {
                    storageGateway.defaultSharedRoot()?.let { File(it, "Mio") }
                } else {
                    null
                }
            },
        )
    }
}

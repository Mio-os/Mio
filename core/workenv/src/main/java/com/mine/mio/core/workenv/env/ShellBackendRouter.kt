package com.mine.mio.core.workenv.env

import com.mine.mio.core.model.AndroidPrivilegeTier
import com.mine.mio.core.workenv.linuxenv.ShellResult
import com.mine.mio.core.workenv.linuxenv.WorkEnvShellException
import com.mine.mio.core.workenv.process.ShellLaunchSpec

// 四轨 Shell 路由分流器（native / container / adb / root）：
// - AUTO：默认走原生；若用户将全局默认执行轨设为 ADB 或 ROOT 且已授权就绪，自动路由至对应特权轨；
// - NATIVE：强制应用/宿主机原生；
// - CONTAINER：显式进入容器环境（要求已绑定工作区且已安装容器）；
// - ADB：显式走 Shizuku Shell（uid=2000，要求用户已开启 ≥ ADB 且 Shizuku 就绪）；
// - ROOT：显式走超级用户（uid=0，要求用户已开启 ROOT 且 su 就绪，并过防变砖单道护栏）。
class ShellBackendRouter(
    val nativeBackend: ShellBackend,
    val containerBackend: ShellBackend? = null,
    val adbBackend: ShellBackend? = null,
    val rootBackend: ShellBackend? = null,
    val preferContainerWhenAvailable: Boolean = false,
    val privilegeGateway: HostPrivilegeGateway? = null,
) : ShellBackend {

    override val id: String = buildString {
        append("router:${nativeBackend.id}:${containerBackend?.id ?: "none"}")
        if (adbBackend != null) append(":${adbBackend.id}")
        if (rootBackend != null) append(":${rootBackend.id}")
    }

    override val shellDisplayName: String
        get() = listOfNotNull(
            nativeBackend.shellDisplayName,
            containerBackend?.shellDisplayName,
            adbBackend?.takeIf { isAdbAuthorized() }?.shellDisplayName,
            rootBackend?.takeIf { isRootAuthorized() }?.shellDisplayName,
        ).joinToString(" / ")

    override val supportsContainer: Boolean = containerBackend?.supportsContainer == true

    override fun isAvailable(envId: String): Boolean =
        nativeBackend.isAvailable(envId) ||
            (envId.isNotBlank() && containerBackend?.isAvailable(envId) == true) ||
            (isAdbAuthorized() && adbBackend?.isAvailable(envId) == true) ||
            (isRootAuthorized() && rootBackend?.isAvailable(envId) == true)

    fun supportedTargetWires(): List<String> = buildList {
        add(ShellTarget.AUTO.wire)
        add(ShellTarget.NATIVE.wire)
        if (containerBackend != null) add(ShellTarget.CONTAINER.wire)
        if (adbBackend != null) add(ShellTarget.ADB.wire)
        if (rootBackend != null) add(ShellTarget.ROOT.wire)
    }

    fun resolveEffectiveTarget(envId: String, requested: ShellTarget): ShellTarget = when (requested) {
        ShellTarget.NATIVE -> ShellTarget.NATIVE
        ShellTarget.CONTAINER -> ShellTarget.CONTAINER
        ShellTarget.ADB -> ShellTarget.ADB
        ShellTarget.ROOT -> ShellTarget.ROOT
        ShellTarget.AUTO -> {
            val defaultTrack = effectiveDefaultPrivilegeTrack()
            when {
                defaultTrack == AndroidPrivilegeTier.ROOT &&
                    rootBackend?.isAvailable(envId) == true -> ShellTarget.ROOT
                defaultTrack == AndroidPrivilegeTier.ADB &&
                    adbBackend?.isAvailable(envId) == true -> ShellTarget.ADB
                else -> {
                    val containerReady = envId.isNotBlank() && containerBackend?.isAvailable(envId) == true
                    if (preferContainerWhenAvailable && containerReady) ShellTarget.CONTAINER else ShellTarget.NATIVE
                }
            }
        }
    }

    fun backendFor(envId: String, requested: ShellTarget): ShellBackend {
        val effective = resolveEffectiveTarget(envId, requested)
        return when (effective) {
            ShellTarget.NATIVE, ShellTarget.AUTO -> nativeBackend
            ShellTarget.CONTAINER -> {
                if (envId.isBlank()) {
                    throw WorkEnvShellException(
                        "当前会话未绑定工作区，无法进入容器环境（请先在「绑定」页绑定工作区并安装容器，或改用 target=native 在原生环境执行）。",
                    )
                }
                containerBackend
                    ?: throw WorkEnvShellException("当前平台未安装或未配置容器环境（可使用 target=native 运行原生 Shell）。")
            }
            ShellTarget.ADB -> {
                if (!isAdbAuthorized()) {
                    throw WorkEnvShellException("未开启 Android ADB（Shizuku）特权模式，请先在设置中启用 ADB 权限后再使用 target=adb。")
                }
                val backend = adbBackend
                    ?: throw WorkEnvShellException("当前平台不支持 ADB（Shizuku）执行轨。")
                if (!backend.isAvailable(envId)) {
                    throw WorkEnvShellException("ADB（Shizuku）未就绪：请先启动 Shizuku 并授予 Mio 权限。")
                }
                backend
            }
            ShellTarget.ROOT -> {
                if (!isRootAuthorized()) {
                    throw WorkEnvShellException("未开启 Android Root 特权模式，请先在设置中启用 Root 权限后再使用 target=root。")
                }
                val backend = rootBackend
                    ?: throw WorkEnvShellException("当前平台不支持 Root 执行轨。")
                if (!backend.isAvailable(envId)) {
                    throw WorkEnvShellException("Root（su）不可用或未授予 Mio 超级用户权限，请检查 Magisk / KernelSU / APatch 授权。")
                }
                backend
            }
        }
    }

    override fun prepareLaunch(request: ShellExecRequest): ShellLaunchSpec? {
        val effective = resolveEffectiveTarget(request.envId, request.target)
        guardPrivilegedCommand(effective, request.command)
        return backendFor(request.envId, effective).prepareLaunch(request.copy(target = effective))
    }

    override suspend fun execute(request: ShellExecRequest): ShellResult {
        val effective = resolveEffectiveTarget(request.envId, request.target)
        guardPrivilegedCommand(effective, request.command)
        return backendFor(request.envId, effective).execute(request.copy(target = effective))
    }

    override fun shutdown() {
        nativeBackend.shutdown()
        containerBackend?.shutdown()
        adbBackend?.shutdown()
        rootBackend?.shutdown()
    }

    // 供 {{executionEnvironment}} 宏实时汇报四轨可用状态，便于模型按需显式切换 target
    fun describeTargets(envId: String): String {
        val nativeReady = nativeBackend.isAvailable(envId)
        val container = containerBackend
        val containerReady = envId.isNotBlank() && container?.isAvailable(envId) == true
        val autoTarget = resolveEffectiveTarget(envId, ShellTarget.AUTO)
        val items = buildList {
            val nativeState = when {
                nativeReady && autoTarget == ShellTarget.NATIVE -> "默认"
                nativeReady -> "可用"
                else -> "不可用"
            }
            add("native=${nativeBackend.shellDisplayName}（$nativeState）")
            if (container != null) {
                val containerState = when {
                    envId.isBlank() -> "需先绑定工作区并安装容器"
                    containerReady && autoTarget == ShellTarget.CONTAINER -> "默认"
                    containerReady -> "可用，显式传 target=container 进入"
                    else -> "未安装"
                }
                add("container=${container.shellDisplayName}（$containerState）")
            }
            if (adbBackend != null) {
                val adbState = when {
                    !isAdbAuthorized() -> "未开启特权开关"
                    !adbBackend.isAvailable(envId) -> "已开启，Shizuku 未就绪"
                    autoTarget == ShellTarget.ADB -> "默认，uid=2000"
                    else -> "可用，显式传 target=adb 进入"
                }
                add("adb=${adbBackend.shellDisplayName}（$adbState）")
            }
            if (rootBackend != null) {
                val rootState = when {
                    !isRootAuthorized() -> "未开启特权开关"
                    !rootBackend.isAvailable(envId) -> "已开启，su 未授权或不可用"
                    autoTarget == ShellTarget.ROOT -> "默认，uid=0"
                    else -> "可用，显式传 target=root 进入"
                }
                add("root=${rootBackend.shellDisplayName}（$rootState）")
            }
        }
        return items.joinToString("、")
    }

    // 审批卡标头：按实际目标如实告知本次执行所在环境与特权身份
    fun approvalLabel(requested: ShellTarget, envId: String = ""): String = when (resolveEffectiveTarget(envId, requested)) {
        ShellTarget.NATIVE, ShellTarget.AUTO -> "原生环境（${nativeBackend.shellDisplayName}，以应用/宿主机身份运行）"
        ShellTarget.CONTAINER -> "容器环境（${containerBackend?.shellDisplayName ?: "proot 容器"}）"
        ShellTarget.ADB -> "ADB 特权环境（${adbBackend?.shellDisplayName ?: "Shizuku shell"}，uid=2000）"
        ShellTarget.ROOT -> "Root 特权环境（${rootBackend?.shellDisplayName ?: "su"}，uid=0）"
    }

    private fun isAdbAuthorized(): Boolean =
        privilegeGateway == null || privilegeGateway.configuredTier().atLeast(AndroidPrivilegeTier.ADB)

    private fun isRootAuthorized(): Boolean =
        privilegeGateway == null || privilegeGateway.configuredTier().atLeast(AndroidPrivilegeTier.ROOT)

    private fun effectiveDefaultPrivilegeTrack(): AndroidPrivilegeTier {
        val gateway = privilegeGateway ?: return AndroidPrivilegeTier.STANDARD
        val configured = gateway.configuredTier()
        val desired = gateway.defaultShellTrack()
        return if (desired.ordinal <= configured.ordinal) desired else configured
    }

    private fun guardPrivilegedCommand(effective: ShellTarget, command: String) {
        if (effective == ShellTarget.ROOT) {
            RootCommandGuard.blockReason(command)?.let { throw WorkEnvShellException(it) }
        }
    }
}

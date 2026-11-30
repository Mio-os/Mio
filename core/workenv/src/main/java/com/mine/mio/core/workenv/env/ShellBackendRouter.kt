package com.mine.mio.core.workenv.env

import com.mine.mio.core.workenv.linuxenv.ShellResult
import com.mine.mio.core.workenv.linuxenv.WorkEnvShellException
import com.mine.mio.core.workenv.process.ShellLaunchSpec

// 双轨 Shell 路由分流器：三端统一「默认走宿主机原生，显式 target=container 进入容器」。
// - AUTO / NATIVE：默认走当前平台原生后端（无需绑定工作区或安装容器即可运行）；
// - CONTAINER：显式进入容器环境（要求已绑定工作区且已安装/配置容器，否则返回清晰指引）。
class ShellBackendRouter(
    val nativeBackend: ShellBackend,
    val containerBackend: ShellBackend? = null,
    val preferContainerWhenAvailable: Boolean = false,
) : ShellBackend {

    override val id: String = "router:${nativeBackend.id}:${containerBackend?.id ?: "none"}"

    override val shellDisplayName: String
        get() = if (containerBackend != null) {
            "${nativeBackend.shellDisplayName} / ${containerBackend.shellDisplayName}"
        } else {
            nativeBackend.shellDisplayName
        }

    override val supportsContainer: Boolean = containerBackend?.supportsContainer == true

    override fun isAvailable(envId: String): Boolean =
        nativeBackend.isAvailable(envId) || (envId.isNotBlank() && containerBackend?.isAvailable(envId) == true)

    fun resolveEffectiveTarget(envId: String, requested: ShellTarget): ShellTarget = when (requested) {
        ShellTarget.NATIVE -> ShellTarget.NATIVE
        ShellTarget.CONTAINER -> ShellTarget.CONTAINER
        ShellTarget.AUTO -> {
            val containerReady = envId.isNotBlank() && containerBackend?.isAvailable(envId) == true
            if (preferContainerWhenAvailable && containerReady) ShellTarget.CONTAINER else ShellTarget.NATIVE
        }
    }

    fun backendFor(envId: String, requested: ShellTarget): ShellBackend {
        val effective = resolveEffectiveTarget(envId, requested)
        return when (effective) {
            ShellTarget.NATIVE -> nativeBackend
            ShellTarget.CONTAINER -> {
                if (envId.isBlank()) {
                    throw WorkEnvShellException(
                        "当前会话未绑定工作区，无法进入容器环境（请先在「绑定」页绑定工作区并安装容器，或改用 target=native 在原生环境执行）。",
                    )
                }
                containerBackend
                    ?: throw WorkEnvShellException("当前平台未安装或未配置容器环境（可使用 target=native 运行原生 Shell）。")
            }
            ShellTarget.AUTO -> nativeBackend
        }
    }

    override fun prepareLaunch(request: ShellExecRequest): ShellLaunchSpec? =
        backendFor(request.envId, request.target).prepareLaunch(request)

    override suspend fun execute(request: ShellExecRequest): ShellResult {
        val backend = backendFor(request.envId, request.target)
        return backend.execute(request)
    }

    override fun shutdown() {
        nativeBackend.shutdown()
        containerBackend?.shutdown()
    }

    // 供 {{executionEnvironment}} 宏实时汇报双轨可用状态，便于模型按需显式切换 target=container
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
        }
        return items.joinToString("、")
    }

    // 审批卡标头：按请求 target 如实告知本次执行所在环境与身份
    fun approvalLabel(requested: ShellTarget): String = when (requested) {
        ShellTarget.NATIVE -> "原生环境（${nativeBackend.shellDisplayName}，以应用/宿主机身份运行）"
        ShellTarget.CONTAINER -> "容器环境（${containerBackend?.shellDisplayName ?: "proot 容器"}）"
        ShellTarget.AUTO -> if (preferContainerWhenAvailable && containerBackend != null) {
            "自动环境（已装容器走 ${containerBackend.shellDisplayName}，未装走 ${nativeBackend.shellDisplayName}）"
        } else {
            "原生环境（${nativeBackend.shellDisplayName}，以应用/宿主机身份运行）"
        }
    }
}

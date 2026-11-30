package com.mine.mio.core.model

import java.util.UUID

// 宿主创建的进程内任务身份。source 是事件事实，不能代替这个授权归属。
data class RunAuthority(
    val ownerSessionId: String,
    val chainId: String,
    val role: Role,
    val grantId: String? = null,
) {
    enum class Role { MAIN_INTERACTIVE, DELEGATED, DETACHED }
    val interactive: Boolean get() = role != Role.DETACHED

    fun delegate() = copy(role = if (interactive) Role.DELEGATED else Role.DETACHED)

    companion object {
        fun user(ownerSessionId: String) = RunAuthority(ownerSessionId, UUID.randomUUID().toString(), Role.MAIN_INTERACTIVE)
    }
}

// 显式运行能力位：取代各钩子与编排器内散落的 RunSource 硬编码分支；支持经 RunContext.capabilitiesOverride 显式覆写。
data class RunCapabilities(
    val allowInterventions: Boolean,
    val allowRoundAutomation: Boolean,
    val allowMemoryExtraction: Boolean,
    val allowScheduleTools: Boolean,
    val allowGoalContinuation: Boolean,
) {
    companion object {
        fun forRun(source: RunSource?, context: RunContext): RunCapabilities {
            context.capabilitiesOverride?.let { return it }
            val isMainUser = source == RunSource.USER && context.userInitiated && context.automationTaskId == null
            return RunCapabilities(
                allowInterventions = isMainUser && context.overrideConfig == null,
                allowRoundAutomation = isMainUser,
                allowMemoryExtraction = isMainUser,
                allowScheduleTools = source != RunSource.SCHEDULE,
                allowGoalContinuation = source != RunSource.SUBAGENT,
            )
        }
    }
}

// 不序列化权限。配置覆盖与授权一起随因果链传递，避免自动化返回后误用主会话资源。
data class RunContext(
    val authority: RunAuthority? = null,
    val overrideConfig: SessionConfig? = null,
    val automationTaskId: String? = null,
    val userInitiated: Boolean = false,
    // true = 本次运行内派生的后台 Job 默认静默（notify=false），适用于静默运行后干预，不唤醒主会话烧 token。
    val silentBackgroundJobs: Boolean = false,
    val outputOrigin: RunOutputOrigin? = null,
    // 可选能力位覆写：非 null 时直接替代基于 RunSource 的默认推导。
    val capabilitiesOverride: RunCapabilities? = null,
) {
    fun capabilities(source: RunSource?): RunCapabilities = RunCapabilities.forRun(source, this)

    fun continuation() = copy(userInitiated = false, capabilitiesOverride = null, authority = authority?.let {
        if (it.role == RunAuthority.Role.MAIN_INTERACTIVE) it.copy(grantId = null) else it
    })
    fun compatible(other: RunContext) = continuation() == other.continuation()

    companion object {
        fun user(ownerSessionId: String) = RunContext(RunAuthority.user(ownerSessionId), userInitiated = true)
    }
}

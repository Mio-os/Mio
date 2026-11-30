package com.mine.mio.core.automation.engine

import com.mine.mio.core.domain.harness.ServiceKey

// 自动化执行与调度策略配置（挂入 HarnessContext.services，默认值与既有行为一致）。
data class AutomationExecutionConfig(
    val beforeReplyTotalTimeoutMs: Long = 20_000L,
    val beforeReplyTaskTimeoutMs: Long = 15_000L,
    val afterReplyTimeoutMs: Long = 125_000L,
    val maxSteps: Int = 8,
    val tickIntervalMs: Long = 30_000L,
    val missThreshold: Int = 3,
) {
    companion object {
        val SERVICE_KEY: ServiceKey<AutomationExecutionConfig> =
            ServiceKey("automation.execution_config")
    }
}

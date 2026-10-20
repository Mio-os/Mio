package com.mine.minechat.core.domain

/**
 * 备份/恢复维护闸：快照与替换期间，后台写入方（清扫/沉淀/播种）应短路。
 * 只是一个进程内开关；真正的互斥由 DataBackupRepository 自己保证。
 */
object MaintenanceGate {
    @Volatile
    private var active = false

    @Volatile
    private var cancelled = false

    fun isActive(): Boolean = active

    fun enter() {
        active = true
        cancelled = false
    }

    fun exit() {
        active = false
        cancelled = false
    }

    /** 请求取消当前操作；只在文件替换（关库）之前生效。 */
    fun cancel() {
        cancelled = true
    }

    fun isCancelled(): Boolean = cancelled
}
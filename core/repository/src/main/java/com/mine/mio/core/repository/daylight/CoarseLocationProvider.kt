package com.mine.mio.core.repository.daylight

// 单次粗定位采样结果（经纬度 + 系统采样时间戳）
data class CoarseFix(
    val latitude: Double,
    val longitude: Double,
    val timestampMillis: Long,
)

// 系统粗定位来源抽象：隔离 Android LocationManager，使 DaylightRepositoryImpl 可在纯 JVM 运行与单测。
interface CoarseLocationSource {
    fun hasLocationPermission(): Boolean
    fun lastKnownLocation(): CoarseFix?
    suspend fun requestFreshLocation(): CoarseFix?
}

// 桌面 / 服务器 JVM 默认空实现（无定位权限，由 DaylightRepositoryImpl 按默认曲线兜底）。
object NoOpCoarseLocationSource : CoarseLocationSource {
    override fun hasLocationPermission(): Boolean = false
    override fun lastKnownLocation(): CoarseFix? = null
    override suspend fun requestFreshLocation(): CoarseFix? = null
}

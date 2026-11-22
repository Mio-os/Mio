package com.mine.minechat.core.repository.daylight

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.PackageManager
import android.location.Location
import android.location.LocationListener
import android.location.LocationManager
import android.os.Build
import android.os.Bundle
import android.os.CancellationSignal
import android.os.Looper
import androidx.annotation.RequiresApi
import com.mine.minechat.core.model.log.MineLog
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.coroutines.resume

// 单次粗定位采样结果（经纬度 + 系统采样时间戳）
internal data class CoarseFix(
    val latitude: Double,
    val longitude: Double,
    val timestampMillis: Long,
)

// 系统粗定位来源抽象：隔离 Android LocationManager，使 DaylightRepositoryImpl 可在纯 JVM 单测。
internal interface CoarseLocationSource {
    fun hasLocationPermission(): Boolean
    fun lastKnownLocation(): CoarseFix?
    suspend fun requestFreshLocation(): CoarseFix?
}

// 原生 LocationManager 粗定位适配（零 GMS 依赖）：优先 FUSED / NETWORK，超时即放弃，不阻塞调用方。
internal class AndroidCoarseLocationSource(
    private val context: Context,
) : CoarseLocationSource {

    private val locationManager: LocationManager?
        get() = context.getSystemService(Context.LOCATION_SERVICE) as? LocationManager

    override fun hasLocationPermission(): Boolean {
        val coarse = context.checkSelfPermission(Manifest.permission.ACCESS_COARSE_LOCATION) ==
            PackageManager.PERMISSION_GRANTED
        val fine = context.checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) ==
            PackageManager.PERMISSION_GRANTED
        return coarse || fine
    }

    @SuppressLint("MissingPermission")
    override fun lastKnownLocation(): CoarseFix? {
        if (!hasLocationPermission()) return null
        val manager = locationManager ?: return null
        val candidates = passiveProviders().mapNotNull { provider ->
            runCatching { manager.getLastKnownLocation(provider) }.getOrNull()
        }
        val freshest = candidates.maxByOrNull { it.time } ?: return null
        return freshest.toCoarseFix()
    }

    @SuppressLint("MissingPermission")
    override suspend fun requestFreshLocation(): CoarseFix? {
        if (!hasLocationPermission()) return null
        val manager = locationManager ?: return null
        val provider = pickActiveProvider(manager) ?: return null
        return withTimeoutOrNull(LOCATION_TIMEOUT_MS) {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                requestApi30(manager, provider)
            } else {
                requestLegacy(manager, provider)
            }
        }
    }

    @RequiresApi(Build.VERSION_CODES.R)
    @SuppressLint("MissingPermission")
    private suspend fun requestApi30(manager: LocationManager, provider: String): CoarseFix? =
        suspendCancellableCoroutine { cont ->
            val signal = CancellationSignal()
            cont.invokeOnCancellation { signal.cancel() }
            runCatching {
                manager.getCurrentLocation(provider, signal, context.mainExecutor) { location ->
                    if (cont.isActive) cont.resume(location?.toCoarseFix())
                }
            }.onFailure { error ->
                MineLog.w(TAG, "粗定位请求失败（API30+ provider=$provider）", error)
                if (cont.isActive) cont.resume(null)
            }
        }

    @SuppressLint("MissingPermission")
    @Suppress("DEPRECATION")
    private suspend fun requestLegacy(manager: LocationManager, provider: String): CoarseFix? =
        suspendCancellableCoroutine { cont ->
            val listener = object : LocationListener {
                override fun onLocationChanged(location: Location) {
                    if (cont.isActive) cont.resume(location.toCoarseFix())
                }

                override fun onProviderDisabled(provider: String) {
                    if (cont.isActive) cont.resume(null)
                }

                override fun onProviderEnabled(provider: String) = Unit

                @Deprecated("Android legacy callback")
                override fun onStatusChanged(provider: String?, status: Int, extras: Bundle?) = Unit
            }
            cont.invokeOnCancellation {
                runCatching { manager.removeUpdates(listener) }
            }
            runCatching {
                manager.requestSingleUpdate(provider, listener, Looper.getMainLooper())
            }.onFailure { error ->
                MineLog.w(TAG, "粗定位请求失败（legacy provider=$provider）", error)
                if (cont.isActive) cont.resume(null)
            }
        }

    private fun passiveProviders(): List<String> = buildList {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) add(LocationManager.FUSED_PROVIDER)
        add(LocationManager.NETWORK_PROVIDER)
        add(LocationManager.PASSIVE_PROVIDER)
        add(LocationManager.GPS_PROVIDER)
    }

    private fun pickActiveProvider(manager: LocationManager): String? {
        val preferred = buildList {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) add(LocationManager.FUSED_PROVIDER)
            add(LocationManager.NETWORK_PROVIDER)
            add(LocationManager.GPS_PROVIDER)
        }
        return preferred.firstOrNull { provider ->
            runCatching { manager.isProviderEnabled(provider) }.getOrDefault(false)
        }
    }

    private fun Location.toCoarseFix(): CoarseFix? {
        if (!latitude.isFinite() || !longitude.isFinite()) return null
        val ts = if (time > 0L) time else System.currentTimeMillis()
        return CoarseFix(latitude = latitude, longitude = longitude, timestampMillis = ts)
    }

    private companion object {
        const val TAG = "DaylightLocation"
        const val LOCATION_TIMEOUT_MS = 5_000L
    }
}

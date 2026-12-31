package com.mine.mio.core.container.android

import android.content.Context
import android.os.Process
import com.mine.mio.core.domain.coroutines.runSuspendCatching
import com.mine.mio.core.domain.privilege.AdbShellExecutor
import com.mine.mio.core.domain.privilege.AndroidPrivilegeRepository
import com.mine.mio.core.model.AndroidPrivilegeStatus
import com.mine.mio.core.model.AndroidPrivilegeTier
import com.mine.mio.core.model.log.MineLog
import com.mine.mio.core.container.env.HostPrivilegeGateway
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

// Android 三层特权管理器（唯一真相源）：
// 同时实现 platform:container 的 HostPrivilegeGateway 与 api:contract 的 AndroidPrivilegeRepository。
// 默认 configuredTier = STANDARD（零冷启 su 探测，不弹 Magisk/KSU 弹窗），仅用户开启或手动探测时实测 su。
class AndroidPrivilegeManager(
    context: Context,
    private val rootBackend: RootShellBackend,
    private val adbExecutor: AdbShellExecutor? = null,
) : HostPrivilegeGateway, AndroidPrivilegeRepository {

    private val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    @Volatile
    private var configured: AndroidPrivilegeTier = AndroidPrivilegeTier.parse(prefs.getString(KEY_TIER, null))

    @Volatile
    private var defaultTrack: AndroidPrivilegeTier = clampTrack(
        AndroidPrivilegeTier.parse(prefs.getString(KEY_DEFAULT_TRACK, null)),
        configured,
    )

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val _status = MutableStateFlow(buildStatus(probeRoot = false))
    override val status: StateFlow<AndroidPrivilegeStatus> = _status.asStateFlow()

    init {
        // 已配置高特权档位时在冷启动后台自动执行一次轻量探测，避免用户未访问权限页前一直冻结在 STANDARD
        if (configured != AndroidPrivilegeTier.STANDARD) {
            scope.launch {
                runSuspendCatching { refreshPassive() }.onFailure {
                    MineLog.w("AndroidPrivilegeManager", "冷启动探测特权状态失败", it)
                }
            }
        }
    }

    override fun configuredTier(): AndroidPrivilegeTier = configured

    override fun defaultShellTrack(): AndroidPrivilegeTier = clampTrack(defaultTrack, configured)

    override fun effectiveTier(): AndroidPrivilegeTier {
        syncLiveAdbStateIfChanged()
        return _status.value.effectiveTier
    }

    override fun isAdbReady(): Boolean = configured.atLeast(AndroidPrivilegeTier.ADB) && adbExecutor?.ready == true

    override fun isRootReady(): Boolean {
        if (!configured.atLeast(AndroidPrivilegeTier.ROOT)) return false
        return rootBackend.isAvailable("") || adbExecutor?.isRootUid == true
    }

    override fun currentStatus(): AndroidPrivilegeStatus {
        syncLiveAdbStateIfChanged()
        return _status.value
    }

    private val statusLock = Any()

    private fun syncLiveAdbStateIfChanged() {
        val adbReadyNow = adbExecutor?.ready == true
        val adbRootNow = adbExecutor?.isRootUid == true
        val cur = _status.value
        if (cur.adbReady != adbReadyNow || cur.adbIsRoot != adbRootNow) {
            synchronized(statusLock) {
                val latest = _status.value
                if (latest.adbReady != adbReadyNow || latest.adbIsRoot != adbRootNow) {
                    _status.value = buildStatus(probeRoot = false)
                }
            }
        }
    }

    override suspend fun refresh(): AndroidPrivilegeStatus = withContext(Dispatchers.IO) {
        rootBackend.invalidateProbe()
        synchronized(statusLock) {
            val next = buildStatus(probeRoot = true)
            _status.value = next
            next
        }
    }

    override suspend fun refreshPassive(): AndroidPrivilegeStatus = withContext(Dispatchers.IO) {
        val shouldProbeRoot = configured == AndroidPrivilegeTier.ROOT
        // 已开启 Root 档但尚未成功过（例如重启后或刚在 Root 管理器放行返回）：重测一次；已授权则复用缓存避免重复 fork。
        if (shouldProbeRoot && rootBackend.lastProbe()?.available != true) {
            rootBackend.invalidateProbe()
        }
        synchronized(statusLock) {
            val next = buildStatus(probeRoot = shouldProbeRoot)
            _status.value = next
            next
        }
    }

    override suspend fun setConfiguredTier(tier: AndroidPrivilegeTier): AndroidPrivilegeStatus = withContext(Dispatchers.IO) {
        synchronized(statusLock) {
            configured = tier
            defaultTrack = clampTrack(defaultTrack, tier)
            prefs.edit()
                .putString(KEY_TIER, configured.name)
                .putString(KEY_DEFAULT_TRACK, defaultTrack.name)
                .apply()
            val shouldProbeRoot = tier == AndroidPrivilegeTier.ROOT
            if (shouldProbeRoot && rootBackend.lastProbe()?.available != true) {
                rootBackend.invalidateProbe()
            }
            val next = buildStatus(probeRoot = shouldProbeRoot)
            _status.value = next
            next
        }
    }

    override suspend fun setDefaultShellTrack(track: AndroidPrivilegeTier): AndroidPrivilegeStatus = withContext(Dispatchers.IO) {
        synchronized(statusLock) {
            defaultTrack = clampTrack(track, configured)
            prefs.edit().putString(KEY_DEFAULT_TRACK, defaultTrack.name).apply()
            val next = buildStatus(probeRoot = defaultTrack == AndroidPrivilegeTier.ROOT)
            _status.value = next
            next
        }
    }

    private fun buildStatus(probeRoot: Boolean): AndroidPrivilegeStatus {
        val adbReady = adbExecutor?.ready == true
        val adbIsRoot = adbExecutor?.isRootUid == true
        val rootProbe = if (probeRoot) rootBackend.probe(forceRefresh = false) else rootBackend.lastProbe()
        val rootAvailable = adbIsRoot || rootProbe?.available == true
        val suDetected = rootAvailable || rootBackend.hasSuBinary()
        val rootProvider = when {
            rootProbe?.available == true -> rootProbe.provider
            adbIsRoot -> "Shizuku (root)"
            else -> ""
        }
        val effective = when {
            configured == AndroidPrivilegeTier.ROOT && rootAvailable -> AndroidPrivilegeTier.ROOT
            configured.atLeast(AndroidPrivilegeTier.ADB) && adbReady -> AndroidPrivilegeTier.ADB
            else -> AndroidPrivilegeTier.STANDARD
        }
        val uid = when (effective) {
            AndroidPrivilegeTier.ROOT -> 0
            AndroidPrivilegeTier.ADB -> if (adbIsRoot) 0 else SHELL_UID
            AndroidPrivilegeTier.STANDARD -> Process.myUid()
        }
        return AndroidPrivilegeStatus(
            configuredTier = configured,
            defaultShellTrack = clampTrack(defaultTrack, configured),
            effectiveTier = effective,
            adbReady = adbReady,
            adbIsRoot = adbIsRoot,
            suDetected = suDetected,
            rootAvailable = rootAvailable,
            rootProvider = rootProvider,
            effectiveUid = uid,
        )
    }

    private fun clampTrack(track: AndroidPrivilegeTier, ceiling: AndroidPrivilegeTier): AndroidPrivilegeTier =
        if (track.ordinal <= ceiling.ordinal) track else ceiling

    companion object {
        private const val PREFS_NAME = "mio_android_privilege"
        private const val KEY_TIER = "configured_tier"
        private const val KEY_DEFAULT_TRACK = "default_shell_track"
        private const val SHELL_UID = 2000
    }
}

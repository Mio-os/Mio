package com.mine.mio.feature.settings

import com.mine.mio.core.domain.repository.AutoStartJumpResult
import com.mine.mio.core.domain.repository.MobileAdbState
import com.mine.mio.core.domain.repository.MobileStatusRepository
import com.mine.mio.core.domain.repository.SystemPermissionGateway
import com.mine.mio.core.domain.repository.SystemPermissionSnapshot
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test

@OptIn(ExperimentalCoroutinesApi::class)
class PermissionsViewModelTest {

    private val dispatcher = StandardTestDispatcher()

    @BeforeEach
    fun setUp() {
        Dispatchers.setMain(dispatcher)
    }

    @AfterEach
    fun tearDown() {
        Dispatchers.resetMain()
    }

    @Test
    fun `汇总系统权限快照与设备操控流并在刷新时同步最新值`() = runTest(dispatcher) {
        val gateway = FakeSystemPermissionGateway(
            current = SystemPermissionSnapshot(
                notificationAllowed = true,
                batteryOptimizationIgnored = false,
                overlayGranted = true,
                allFilesGranted = false,
                hasAssociatedStart = true,
                autoStartPathHint = "设置 → 应用 → 应用自启动",
            ),
        )
        val mobile = FakeMobileStatusRepository()
        val vm = PermissionsViewModel(gateway, mobile)
        advanceUntilIdle()

        assertTrue(vm.uiState.value.snapshot.notificationAllowed)
        assertTrue(vm.uiState.value.snapshot.overlayGranted)
        assertEquals("设置 → 应用 → 应用自启动", vm.uiState.value.snapshot.autoStartPathHint)
        assertEquals(MobileAdbState.UNAVAILABLE, vm.uiState.value.adbState)
        assertEquals(1, mobile.refreshCount)

        gateway.current = gateway.current.copy(batteryOptimizationIgnored = true, allFilesGranted = true)
        mobile.accessibility.value = true
        mobile.capture.value = true
        mobile.adb.value = MobileAdbState.READY

        vm.refresh()
        advanceUntilIdle()

        assertTrue(vm.uiState.value.snapshot.batteryOptimizationIgnored)
        assertTrue(vm.uiState.value.snapshot.allFilesGranted)
        assertTrue(vm.uiState.value.accessibilityEnabled)
        assertTrue(vm.uiState.value.captureReady)
        assertEquals(MobileAdbState.READY, vm.uiState.value.adbState)
        assertEquals(2, mobile.refreshCount)
    }

    @Test
    fun `点击 ADB 按当前状态分流到授权申请或启动 Shizuku`() = runTest(dispatcher) {
        val gateway = FakeSystemPermissionGateway()
        val mobile = FakeMobileStatusRepository()
        val vm = PermissionsViewModel(gateway, mobile)
        advanceUntilIdle()

        vm.onAdbClick()
        assertEquals(1, gateway.shizukuOpenCount)
        assertEquals(0, mobile.requestAdbCount)

        mobile.adb.value = MobileAdbState.UNAUTHORIZED
        advanceUntilIdle()

        vm.onAdbClick()
        assertEquals(1, mobile.requestAdbCount)
    }

    @Test
    fun `各项跳转动作透传到底层权限网关`() = runTest(dispatcher) {
        val gateway = FakeSystemPermissionGateway()
        val mobile = FakeMobileStatusRepository()
        val vm = PermissionsViewModel(gateway, mobile)
        advanceUntilIdle()

        vm.onOpenNotificationSettings()
        vm.onRequestBatteryOptimization()
        val autoRes = vm.onOpenAutoStartSettings()
        val assocRes = vm.onOpenAssociatedStartSettings()
        vm.onOpenOverlaySettings()
        vm.onOpenAllFilesSettings()
        vm.onOpenAccessibilitySettings()
        vm.onOpenAppDetailsSettings()

        assertEquals(AutoStartJumpResult.SYSTEM_SETTINGS_FALLBACK, autoRes)
        assertEquals(AutoStartJumpResult.DIRECT, assocRes)
        assertEquals(
            listOf("notify", "battery", "autostart", "associated", "overlay", "all_files", "a11y", "details"),
            gateway.actions,
        )
    }

    private class FakeSystemPermissionGateway(
        var current: SystemPermissionSnapshot = SystemPermissionSnapshot(),
    ) : SystemPermissionGateway {
        val actions = mutableListOf<String>()
        var shizukuOpenCount = 0

        override fun snapshot(): SystemPermissionSnapshot = current
        override fun openNotificationSettings() { actions += "notify" }
        override fun requestBatteryOptimization() { actions += "battery" }
        override fun openAutoStartSettings(): AutoStartJumpResult {
            actions += "autostart"
            return AutoStartJumpResult.SYSTEM_SETTINGS_FALLBACK
        }
        override fun openAssociatedStartSettings(): AutoStartJumpResult {
            actions += "associated"
            return AutoStartJumpResult.DIRECT
        }
        override fun openOverlaySettings() { actions += "overlay" }
        override fun openAllFilesSettings() { actions += "all_files" }
        override fun openAccessibilitySettings() { actions += "a11y" }
        override fun openShizukuApp(): Boolean {
            shizukuOpenCount += 1
            return true
        }
        override fun openAppDetailsSettings() { actions += "details" }
    }

    private class FakeMobileStatusRepository : MobileStatusRepository {
        val accessibility = MutableStateFlow(false)
        val capture = MutableStateFlow(false)
        val adb = MutableStateFlow(MobileAdbState.UNAVAILABLE)
        var requestAdbCount = 0
        var refreshCount = 0

        override val accessibilityEnabled: Flow<Boolean> = accessibility
        override val captureReady: Flow<Boolean> = capture
        override val adbState: Flow<MobileAdbState> = adb
        override fun requestAdbPermission() { requestAdbCount += 1 }
        override suspend fun refresh() { refreshCount += 1 }
    }
}

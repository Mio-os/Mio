package com.mine.mio.core.mobile

import android.accessibilityservice.AccessibilityService
import android.content.Intent
import android.graphics.Bitmap
import android.net.Uri
import android.view.accessibility.AccessibilityEvent
import com.mine.mio.core.device.DeviceAppEntry
import com.mine.mio.core.device.DeviceBackend
import com.mine.mio.core.device.DeviceCapabilities
import com.mine.mio.core.device.DeviceElementHit
import com.mine.mio.core.device.DeviceForegroundApp
import com.mine.mio.core.device.DeviceNotification
import com.mine.mio.core.device.DeviceOpResult
import com.mine.mio.core.device.DeviceScreenshot
import com.mine.mio.core.device.DeviceShellResult
import com.mine.mio.core.domain.workenv.PrivilegedShellExecutor
import com.mine.mio.core.model.HostPlatform
import com.mine.mio.core.model.validateHttpUrl
import java.io.File
import java.util.Locale
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.isActive
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

/**
 * Android 设备操控后端适配器（实现 core:device 的 DeviceBackend）：
 * 完整承接既有的无障碍通道（MobileBridge / MobileNodeFinder / MobileUiTree）、
 * 视觉通道（MobileCapture）与 ADB 通道（MobileAdb / Shizuku），零能力损失。
 */
class AndroidDeviceBackend(
    private val bridge: MobileBridge,
    private val capture: MobileCapture,
    private val adb: MobileAdb,
    private val shotDir: File,
    privilegedShell: PrivilegedShellExecutor? = null,
    private val virtualDisplay: VirtualDisplayController? = null,
) : DeviceBackend {

    private val privilegeFallback = AndroidDevicePrivilegeFallback(adb, privilegedShell)

    override val capabilities = DeviceCapabilities(
        platform = HostPlatform.ANDROID,
        headless = false,
        supportsUiTree = true,
        supportsScreenshot = true,
        supportsNotifications = true,
        supportsAdbShell = true,
        supportsRightClick = false,
        supportsHotkeys = false,
    )

    private fun requireService(): DeviceOpResult.Err? =
        if (bridge.connected) null else DeviceOpResult.Err(MobileBridge.SERVICE_DISABLED_HINT)

    override suspend fun dumpUi(full: Boolean, viaAdb: Boolean): DeviceOpResult<String> {
        if (viaAdb || (!bridge.connected && privilegeFallback.hasPrivilegedShell())) {
            return privilegeFallback.dumpUiXml(ADB_XML_CAP)
        }
        requireService()?.let { return it }
        val roots = bridge.allRoots()
        if (roots.isEmpty()) return DeviceOpResult.Err("当前无法读取界面（前台可能是锁屏，或目标界面尚未就绪）")
        val snapshot = MobileNodeFinder.snapshotWindows(roots, MobileTreeOptions.DEFAULT_MAX_DEPTH)
        return DeviceOpResult.Ok(MobileUiTree.serialize(snapshot, MobileTreeOptions(full = full)))
    }

    override suspend fun findElements(
        text: String?,
        id: String?,
        desc: String?,
        exact: Boolean,
        limit: Int,
    ): DeviceOpResult<Pair<List<DeviceElementHit>, List<DeviceElementHit>>> {
        requireService()?.let { return it }
        val roots = bridge.allRoots()
        if (roots.isEmpty()) return DeviceOpResult.Err("当前无法读取界面（前台可能是锁屏或界面未就绪）")
        val hits = MobileNodeFinder.find(roots, text, id, desc, exact, limit)
            .mapIndexed { i, node -> MobileNodeFinder.toHit(node, i).toDeviceHit() }
        val near = if (hits.isEmpty() && text != null) {
            MobileNodeFinder.nearestTextHits(roots, text, limit).map { it.toDeviceHit() }
        } else {
            emptyList()
        }
        return DeviceOpResult.Ok(hits to near)
    }

    override suspend fun clickElement(text: String?, id: String?, desc: String?, exact: Boolean): DeviceOpResult<String> {
        requireService()?.let { return it }
        val roots = bridge.allRoots()
        if (roots.isEmpty()) return DeviceOpResult.Err("当前无法读取界面（前台可能是锁屏或界面未就绪）")
        val found = MobileNodeFinder.find(roots, text, id, desc, exact, 1)
        if (found.isEmpty()) {
            val near = if (text != null) MobileNodeFinder.nearestTextHits(roots, text, 5).map { it.toDeviceHit() } else emptyList()
            val candidates = if (near.isEmpty()) "没有可用的相近文本候选" else "相近候选：\n${formatHits(near)}"
            return DeviceOpResult.Ok("未找到可点击的控件。$candidates\n可先用 device_dump_ui 查看当前界面结构。")
        }
        val node = found.first()
        return if (MobileNodeFinder.click(node)) {
            val label = node.text?.toString().orEmpty()
                .ifBlank { node.contentDescription?.toString().orEmpty() }
                .ifBlank { node.viewIdResourceName.orEmpty() }
            DeviceOpResult.Ok("已点击「$label」。界面若有变化，可用 device_wait_for 等结果就绪")
        } else {
            DeviceOpResult.Err("控件不可点击（自身与祖先都无点击能力），可改用 device_tap 点它的中心坐标")
        }
    }

    override suspend fun screenshot(): DeviceOpResult<DeviceScreenshot> {
        // 后台虚拟副屏激活时优先零打扰直抓副屏画面
        virtualDisplay?.takeIf { it.activeDisplayId != null }?.let { vd ->
            if (!shotDir.exists()) shotDir.mkdirs()
            val outFile = File(shotDir, "vd_shot_${System.currentTimeMillis()}.jpg")
            return vd.captureFrame(outFile)
        }
        // 特权优先：Root / ADB screencap -p 零弹窗且支持后台与安全页面；未开启或失败时平滑回退 MediaProjection
        privilegeFallback.captureScreenshot(::downscale, ::writeJpeg)?.let { return it }
        if (!capture.ready.value) {
            return DeviceOpResult.Err("视觉通道未授权：请到 本地工具 → Device use 工具 → 右上角设置 → 视觉通道 → 去授权，或开启 ADB / Root 特权免弹窗截屏")
        }
        return withContext(Dispatchers.IO) {
            val raw = capture.capture()
                ?: return@withContext DeviceOpResult.Err("截图失败（屏幕可能被安全策略保护，或系统未渲染出画面）")
            val screen = capture.screen()
                ?: return@withContext DeviceOpResult.Err("视觉通道未就绪，稍等后重试")
            val scaled = downscale(raw)
            try {
                val imageW = scaled.width
                val imageH = scaled.height
                val file = runCatching { writeJpeg(scaled) }
                    .getOrElse { return@withContext DeviceOpResult.Err("截图落盘失败：${it.message}") }
                DeviceOpResult.Ok(
                    DeviceScreenshot(
                        fileUri = "file://${file.absolutePath}",
                        screenWidth = screen.first,
                        screenHeight = screen.second,
                        imageWidth = imageW,
                        imageHeight = imageH,
                    ),
                )
            } finally {
                if (scaled !== raw) scaled.recycle()
            }
        }
    }

    override suspend fun tap(x: Int, y: Int, button: String, doubleClick: Boolean): DeviceOpResult<String> {
        virtualDisplay?.takeIf { it.activeDisplayId != null }?.let { return it.tap(x, y, doubleClick) }
        if (!bridge.connected) {
            return if (privilegeFallback.hasPrivilegedShell()) privilegeFallback.tap(x, y, doubleClick)
            else DeviceOpResult.Err(MobileBridge.SERVICE_DISABLED_HINT)
        }
        val size = bridge.screenSize()
        if (size != null && (x !in 0 until size.first || y !in 0 until size.second)) {
            return DeviceOpResult.Err("坐标 ($x, $y) 超出屏幕范围 ${size.first}x${size.second}")
        }
        if (bridge.tap(x, y)) {
            if (doubleClick) {
                delay(60L)
                bridge.tap(x, y)
            }
            return DeviceOpResult.Ok("已点击 ($x, $y)。界面若有变化，可用 device_wait_for 等结果就绪")
        }
        return if (privilegeFallback.hasPrivilegedShell()) privilegeFallback.tap(x, y, doubleClick)
        else adbFallback("input tap $x $y", "点击 ($x, $y)")
    }

    override suspend fun longPress(x: Int, y: Int, durationMs: Long): DeviceOpResult<String> {
        virtualDisplay?.takeIf { it.activeDisplayId != null }?.let { return it.longPress(x, y, durationMs) }
        if (!bridge.connected) {
            return if (privilegeFallback.hasPrivilegedShell()) privilegeFallback.longPress(x, y, durationMs)
            else DeviceOpResult.Err(MobileBridge.SERVICE_DISABLED_HINT)
        }
        val size = bridge.screenSize()
        if (size != null && (x !in 0 until size.first || y !in 0 until size.second)) {
            return DeviceOpResult.Err("坐标 ($x, $y) 超出屏幕范围 ${size.first}x${size.second}")
        }
        if (bridge.longPress(x, y, durationMs)) return DeviceOpResult.Ok("已长按 ($x, $y) ${durationMs}ms")
        return if (privilegeFallback.hasPrivilegedShell()) privilegeFallback.longPress(x, y, durationMs)
        else adbFallback("input swipe $x $y ${x + 1} $y $durationMs", "长按 ($x, $y)")
    }

    override suspend fun swipe(direction: String, distance: Float): DeviceOpResult<String> {
        virtualDisplay?.takeIf { it.activeDisplayId != null }?.let { return it.swipe(direction, distance) }
        if (!bridge.connected) {
            return if (privilegeFallback.hasPrivilegedShell()) {
                privilegeFallback.swipe(direction, distance, bridge.screenSize())
            } else {
                DeviceOpResult.Err(MobileBridge.SERVICE_DISABLED_HINT)
            }
        }
        val coords = bridge.swipeCoords(direction, distance)
            ?: return DeviceOpResult.Err("滑动未完成（方向不合法或屏幕信息未就绪）")
        val (start, end) = coords
        if (bridge.swipe(direction, distance)) {
            return DeviceOpResult.Ok("已向 $direction 滑动（距离比例 $distance）。列表内容变化后可重新 device_dump_ui")
        }
        return if (privilegeFallback.hasPrivilegedShell()) {
            privilegeFallback.swipe(direction, distance, bridge.screenSize())
        } else {
            adbFallback("input swipe ${start[0]} ${start[1]} ${end[0]} ${end[1]} 300", "向 $direction 滑动")
        }
    }

    override suspend fun systemAction(action: String, hotkey: String?): DeviceOpResult<String> {
        virtualDisplay?.takeIf { it.activeDisplayId != null && action != "notifications" }?.let { return it.systemAction(action) }
        if (!bridge.connected) {
            return if (privilegeFallback.hasPrivilegedShell()) privilegeFallback.systemAction(action)
            else DeviceOpResult.Err(MobileBridge.SERVICE_DISABLED_HINT)
        }
        val global = when (action) {
            "back" -> AccessibilityService.GLOBAL_ACTION_BACK
            "home" -> AccessibilityService.GLOBAL_ACTION_HOME
            "recents" -> AccessibilityService.GLOBAL_ACTION_RECENTS
            "notifications" -> AccessibilityService.GLOBAL_ACTION_NOTIFICATIONS
            else -> return DeviceOpResult.Err("action 只支持 back / home / recents / notifications")
        }
        return if (bridge.globalAction(global)) {
            DeviceOpResult.Ok("已执行系统导航：$action")
        } else if (privilegeFallback.hasPrivilegedShell()) {
            privilegeFallback.systemAction(action)
        } else {
            DeviceOpResult.Err("系统导航执行失败（个别 ROM 可能限制 recents）")
        }
    }

    override suspend fun inputText(text: String, targetText: String?, targetId: String?, targetDesc: String?): DeviceOpResult<String> {
        requireService()?.let { return it }
        val roots = bridge.allRoots()
        if (roots.isEmpty()) return DeviceOpResult.Err("当前无法读取界面（前台可能是锁屏或界面未就绪）")
        val target = MobileNodeFinder.find(roots, targetText, targetId, targetDesc, false, 1).firstOrNull()
        if (target != null) {
            if (!MobileNodeFinder.click(target)) return DeviceOpResult.Err("目标控件不可点击，无法聚焦输入框")
            delay(300L)
        }
        val editable = MobileNodeFinder.focusedEditable(bridge.allRoots().ifEmpty { roots })
            ?: return DeviceOpResult.Err("屏幕上没有可编辑输入框")
        return if (MobileNodeFinder.setText(editable, text)) {
            DeviceOpResult.Ok("已输入 ${text.length} 个字符")
        } else {
            DeviceOpResult.Err("输入失败（该输入框可能限制程序化设置，可改用系统输入法手动输入）")
        }
    }

    override suspend fun scrollToElement(
        text: String,
        id: String?,
        desc: String?,
        direction: String,
        maxSwipes: Int,
    ): DeviceOpResult<String> {
        requireService()?.let { return it }
        val textQuery = text.takeIf { it.isNotBlank() }
        val label = textQuery ?: id?.takeIf { it.isNotBlank() } ?: desc?.takeIf { it.isNotBlank() } ?: "目标元素"
        var swipes = 0
        while (true) {
            val roots = bridge.allRoots()
            if (roots.isNotEmpty() && MobileNodeFinder.find(roots, textQuery, id, desc, false, 1).isNotEmpty()) {
                return DeviceOpResult.Ok(if (swipes == 0) "目标已在当前屏幕：「$label」" else "已滚动 $swipes 次找到「$label」")
            }
            if (swipes >= maxSwipes) break
            if (!bridge.swipe(direction, 0.5f)) return DeviceOpResult.Err("滚动失败（方向不合法或手势被取消）")
            swipes++
            delay(450L)
        }
        return DeviceOpResult.Ok("滚动 $swipes 次未见「$label」：可能不在列表里，或试试反方向（direction=${if (direction == "up") "down" else "up"}）")
    }

    override suspend fun getCurrentApp(): DeviceOpResult<DeviceForegroundApp> {
        if (!bridge.connected) {
            return if (privilegeFallback.hasPrivilegedShell()) privilegeFallback.getCurrentForegroundApp()
            else DeviceOpResult.Err(MobileBridge.SERVICE_DISABLED_HINT)
        }
        val root = bridge.rootNode()
        val pkg = bridge.currentPackage.ifBlank { root?.packageName?.toString().orEmpty() }
        if (pkg.isBlank()) return DeviceOpResult.Err("尚未捕获到前台窗口信息，稍等一秒后重试")
        val activity = bridge.currentActivity.ifBlank { "-" }
        val title = root?.window?.title?.toString().orEmpty()
        return DeviceOpResult.Ok(DeviceForegroundApp(appId = pkg, activityOrProcess = activity, windowTitle = title))
    }

    override suspend fun listApps(filter: String?, limit: Int): DeviceOpResult<List<DeviceAppEntry>> = withContext(Dispatchers.IO) {
        val pm = bridge.context().packageManager
        val entries = pm.getInstalledApplications(0)
            .asSequence()
            .map { app -> app.loadLabel(pm).toString() to app.packageName }
            .filter { (_, pkg) -> pm.getLaunchIntentForPackage(pkg) != null }
            .filter { (label, pkg) -> filter == null || label.contains(filter, true) || pkg.contains(filter, true) }
            .take(limit)
            .map { (label, pkg) -> DeviceAppEntry(label = label, id = pkg) }
            .toList()
        DeviceOpResult.Ok(entries)
    }

    override suspend fun getAppInfo(appId: String): DeviceOpResult<String> = withContext(Dispatchers.IO) {
        val pm = bridge.context().packageManager
        val app = runCatching { pm.getApplicationInfo(appId, 0) }.getOrNull()
            ?: return@withContext DeviceOpResult.Err("未安装应用「$appId」（可用 device_list_apps 查找）")
        val label = app.loadLabel(pm).toString()
        val version = runCatching { pm.getPackageInfo(appId, 0).versionName }.getOrNull() ?: "-"
        val launch = pm.getLaunchIntentForPackage(appId)?.component?.className ?: "-"
        DeviceOpResult.Ok("应用名：$label\n包名：$appId\n版本：$version\n启用：${app.enabled}\n启动 Activity：$launch")
    }

    override suspend fun launchApp(appId: String): DeviceOpResult<String> {
        virtualDisplay?.takeIf { it.activeDisplayId != null }?.let { return it.launchApp(appId) }
        bridge.launchApp(appId)?.let { return DeviceOpResult.Err(it) }
        return if (bridge.connected) {
            DeviceOpResult.Ok("已请求打开 $appId。用 device_wait_for 等它到前台，再用 device_get_current_app 核对")
        } else {
            DeviceOpResult.Ok("已请求打开 $appId（无障碍服务未启用，后续读取/操作界面需先启用）")
        }
    }

    override suspend fun openUrl(url: String): DeviceOpResult<String> = openValidatedUrl(url) { normalized ->
        val intent = Intent(Intent.ACTION_VIEW, Uri.parse(normalized)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        bridge.context().startActivity(intent)
    }

    override suspend fun clipboardGet(): DeviceOpResult<String?> = DeviceOpResult.Ok(bridge.clipboardText())

    override suspend fun clipboardSet(text: String): DeviceOpResult<String> {
        bridge.setClipboardText(text)
        return DeviceOpResult.Ok("已复制 ${text.length} 个字符到剪贴板")
    }

    override suspend fun waitFor(element: String?, appId: String?, durationMs: Int?, timeoutMs: Int): DeviceOpResult<String> {
        if (durationMs != null) {
            val waited = durationMs.coerceAtMost(timeoutMs)
            delay(waited.toLong())
            return DeviceOpResult.Ok("已等待 $waited ms")
        }
        requireService()?.let { return it }
        if (appId != null) {
            if (bridge.currentPackage == appId) return DeviceOpResult.Ok("已在前台：$appId")
            val got = withTimeoutOrNull(timeoutMs.toLong()) {
                bridge.events.first {
                    it.eventType == AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED && it.packageName == appId
                }
            }
            return DeviceOpResult.Ok(
                if (got != null) "已等到：$appId 到前台"
                else "超时 $timeoutMs ms：$appId 未到前台（当前前台 = ${bridge.currentPackage.ifBlank { "未知" }}）",
            )
        }
        val target = element ?: return DeviceOpResult.Err("缺少等待条件")
        val found = withTimeoutOrNull(timeoutMs.toLong()) {
            while (currentCoroutineContext().isActive) {
                val roots = bridge.allRoots()
                if (roots.isNotEmpty() && MobileNodeFinder.find(roots, target, null, null, false, 1).isNotEmpty()) {
                    return@withTimeoutOrNull true
                }
                // 窗口切换事件立即唤醒，同窗口内异步加载按 120ms 节拍按需采样节点树，无需全局订阅 TYPE_WINDOW_CONTENT_CHANGED。
                withTimeoutOrNull(ELEMENT_WAIT_POLL_MS) {
                    bridge.events.first()
                }
            }
            false
        }
        return DeviceOpResult.Ok(
            if (found == true) "已等到：文本「$target」出现"
            else "超时 $timeoutMs ms：未等到「$target」（当前前台 = ${bridge.currentPackage.ifBlank { "未知" }}）",
        )
    }

    override suspend fun readNotifications(limit: Int, onlyToast: Boolean): DeviceOpResult<List<DeviceNotification>> {
        requireService()?.let { return it }
        val items = if (onlyToast) bridge.takeNotifications(limit, "toast") else bridge.takeNotifications(limit)
        return DeviceOpResult.Ok(items.map { DeviceNotification(it.timestamp, it.packageName, it.text) })
    }

    override suspend fun runAdbShell(command: String, timeoutMs: Long): DeviceOpResult<DeviceShellResult> {
        if (!privilegeFallback.hasPrivilegedShell()) {
            return DeviceOpResult.Err("ADB（Shizuku）或 Root 未就绪：请到 本地工具 → Device use 工具 → 右上角设置中开启")
        }
        val res = privilegeFallback.exec(command, timeoutMs)
        return DeviceOpResult.Ok(DeviceShellResult(exitCode = res.exitCode, output = res.output))
    }

    private suspend fun adbFallback(command: String, what: String): DeviceOpResult<String> {
        if (!adb.ready) {
            return DeviceOpResult.Err(
                "$what 未完成（无障碍手势被系统取消）。可开启 ADB（Shizuku）通道兜底：本地工具 → Device use 工具 → 右上角设置 → ADB（Shizuku）",
            )
        }
        val result = adb.run(command)
        return if (result.exitCode == 0) DeviceOpResult.Ok("已通过 ADB 完成：$what")
        else DeviceOpResult.Err("$what 失败：无障碍手势被取消，ADB 回退也失败（${result.output.take(200)}）")
    }

    private fun downscale(bitmap: Bitmap): Bitmap {
        val longEdge = maxOf(bitmap.width, bitmap.height)
        if (longEdge <= MAX_EDGE) return bitmap
        val scale = MAX_EDGE.toFloat() / longEdge
        return Bitmap.createScaledBitmap(
            bitmap,
            (bitmap.width * scale).toInt().coerceAtLeast(1),
            (bitmap.height * scale).toInt().coerceAtLeast(1),
            true,
        )
    }

    private fun writeJpeg(bitmap: Bitmap): File {
        if (!shotDir.exists() && !shotDir.mkdirs() && !shotDir.exists()) error("无法创建目录 ${shotDir.absolutePath}")
        shotDir.listFiles()?.sortedByDescending { it.lastModified() }?.drop(MAX_KEEP)?.forEach { runCatching { it.delete() } }
        val suffix = String.format(Locale.ROOT, "%04x", (0..0xFFFF).random())
        val file = File(shotDir, "shot_${System.currentTimeMillis()}_$suffix.jpg")
        file.outputStream().use { bitmap.compress(Bitmap.CompressFormat.JPEG, JPEG_QUALITY, it) }
        return file
    }

    private fun MobileHit.toDeviceHit() = DeviceElementHit(
        index = index,
        text = text,
        desc = desc,
        id = viewId,
        bounds = bounds.toIntArray(),
        clickable = clickable,
        editable = editable,
        scrollable = scrollable,
    )

    private fun formatHits(hits: List<DeviceElementHit>): String = hits.joinToString("\n") { h ->
        "[${h.index}] text=${h.text} center=(${h.centerX},${h.centerY})"
    }

    companion object {
        private const val ELEMENT_WAIT_POLL_MS = 120L
        private const val DUMP_TIMEOUT_MS = 20_000L
        private const val ADB_XML_CAP = 30_000
        private const val MAX_EDGE = 1568
        private const val JPEG_QUALITY = 85
        private const val MAX_KEEP = 20
    }
}

/**
 * Android `device_open_url` 后端安全闸门（先过统一 `validateHttpUrl`，再构造 `ACTION_VIEW` Intent）：
 * 拒绝 `javascript:`/`data:`/`file:`/`vbscript:`/`intent:`/`content:` 及控制字符等危险地址，
 * 确保即使绕过工具壳直调 `AndroidDeviceBackend.openUrl` 也失败关闭。
 */
internal fun openValidatedUrl(
    rawUrl: String,
    launch: (String) -> Unit,
): DeviceOpResult<String> {
    validateHttpUrl(rawUrl, "url")?.let { return DeviceOpResult.Err(it) }
    val normalized = rawUrl.trim()
    return try {
        launch(normalized)
        DeviceOpResult.Ok("已打开：$normalized")
    } catch (e: Exception) {
        DeviceOpResult.Err("没有应用能打开「$normalized」：${e.message ?: "链接可能无效"}")
    }
}
